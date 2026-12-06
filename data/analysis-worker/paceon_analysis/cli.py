"""Development-only runner; consumer poll and potentially long analysis use separate threads."""
import argparse
import base64
from contextlib import contextmanager
import json
import os
from pathlib import Path
import signal
import threading
import time
from paceon_contracts.summary import canonical, decode, sha256
from paceon_hadoop.raw_lake import RawRunLake
from paceon_hadoop.storage import LocalStore, WebHDFSStore
from .contracts import MAX_RESULT_BYTES, fields, trigger
from .worker import AnalysisWorker, FixtureBindings, Spool

@contextmanager
def single_executor(root):
    """OS releases this lock on crash. One process per local spool, not a distributed lease."""
    Path(root).mkdir(parents=True, exist_ok=True)
    with open(Path(root) / '.executor.lock', 'a+b') as lock:
        if os.name == 'nt':
            import msvcrt
            lock.seek(0, 2)
            if lock.tell() == 0:
                lock.write(b'0'); lock.flush()
            lock.seek(0)
            msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
        else:
            import fcntl
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        try:
            yield
        finally:
            if os.name == 'nt':
                lock.seek(0); msvcrt.locking(lock.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                fcntl.flock(lock, fcntl.LOCK_UN)

class FilePublisher:
    """Local transport fixture. Files do not mean Java/DB has persisted the result."""
    def __init__(self, root):
        self.spool = Spool(root)

    def __call__(self, event):
        self.spool.put(f"{event['event_id']}.json", event)

class KafkaPublisher:
    def __init__(self, producer, topic):
        self.producer, self.topic = producer, topic

    def __call__(self, event):
        delivered = []
        try:
            self.producer.produce(self.topic, key=event['run_id'].encode(), value=canonical(event),
                headers=[('event_id', event['event_id'].encode()), ('schema_version', b'1')],
                on_delivery=lambda error, _: delivered.append(error))
            deadline = time.monotonic() + 12
            while not delivered and time.monotonic() < deadline:
                self.producer.poll(0.2)
            if not delivered or delivered[0] is not None:
                raise OSError('Result delivery unconfirmed')
        except BufferError as exc:
            raise OSError('Producer queue full') from exc

def accept_record(spool, record, topics):
    """Durable inbox before commit. Invalid raw bytes survive in local quarantine."""
    try:
        item = trigger(topics[record.topic()], record.key(), record.value(), record.headers())
        spool.enqueue(item)
    except (ValueError, TypeError, KeyError, UnicodeError) as exc:
        source = {'topic': record.topic(), 'partition': record.partition(), 'offset': record.offset()}
        identity = sha256(canonical(source))
        spool.put(f'quarantine/{identity}.json', dict(source,
            key_base64=base64.b64encode(record.key() or b'').decode(),
            value_base64=base64.b64encode(record.value() or b'').decode(),
            headers=[(key, None if value is None else base64.b64encode(value).decode()) for key,value in record.headers() or ()],
            error_type=type(exc).__name__))

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['run-once', 'consume'])
    parser.add_argument('--bindings', required=True, type=Path)
    parser.add_argument('--state-dir', required=True, type=Path)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument('--local-lake', type=Path)
    source.add_argument('--webhdfs-url')
    parser.add_argument('--hdfs-root', default='/paceon/raw-v2')
    parser.add_argument('--hdfs-user', default='hadoop')
    parser.add_argument('--signal', type=Path)
    parser.add_argument('--outbox-dir', type=Path)
    parser.add_argument('--bootstrap', default='localhost:19092')
    parser.add_argument('--ended-topic', default='paceon.dev.run.ended')
    parser.add_argument('--reprocess-topic', default='paceon.dev.run.reprocess')
    parser.add_argument('--result-topic', default='paceon.dev.run.analysis.completed')
    parser.add_argument('--group', default='paceon-dev-analysis-v1')
    args = parser.parse_args()
    store = LocalStore(args.local_lake) if args.local_lake else WebHDFSStore(
        args.webhdfs_url, root=args.hdfs_root, user=args.hdfs_user)
    spool = Spool(args.state_dir)
    with single_executor(args.state_dir):
        if args.mode == 'run-once':
            if args.outbox_dir is None:
                parser.error('run-once requires --outbox-dir')
            if args.signal:
                item = decode(args.signal.read_bytes())
                fields(item, 'kind event_id payload')
                validated = trigger(item['kind'], item['payload']['run_id'].encode(), canonical(item['payload']),
                                    [('event_id', item['event_id'].encode()), ('schema_version', b'1'), ('trace_id', b'fixture')])
                spool.enqueue(validated)
            worker = AnalysisWorker(RawRunLake(store), FixtureBindings(args.bindings), spool, FilePublisher(args.outbox_dir))
            counts = worker.tick()
            print(json.dumps(counts))
            return 0 if all(key == 'RESULT_PUBLISHED' for key in counts) else 2

        names = [args.ended_topic, args.reprocess_topic, args.result_topic]
        if len(set(names)) != 3 or any(not name.startswith('paceon.dev.') for name in names) or not args.group.startswith('paceon-dev-analysis-'):
            parser.error('Fixture-backed worker requires distinct paceon.dev.* topics and paceon-dev-analysis-* group')
        from confluent_kafka import Consumer, Producer, KafkaException
        consumer = Consumer({'bootstrap.servers': args.bootstrap, 'group.id': args.group,
            'enable.auto.commit': False, 'enable.auto.offset.store': False, 'auto.offset.reset': 'earliest'})
        producer = Producer({'bootstrap.servers': args.bootstrap, 'enable.idempotence': True,
                             'acks': 'all', 'delivery.timeout.ms': 10000,
                             'message.max.bytes': MAX_RESULT_BYTES + 100_000})
        publisher = KafkaPublisher(producer, args.result_topic)
        worker = AnalysisWorker(RawRunLake(store), FixtureBindings(args.bindings), spool, publisher)
        stop = threading.Event()
        failures = []
        def work():
            try:
                while not stop.is_set():
                    try:
                        counts = worker.tick()
                        if counts:
                            print(json.dumps(counts), flush=True)
                    except KafkaException:
                        print('{"RETRY_KAFKA":1}', flush=True)
                    stop.wait(5)
            except BaseException as exc:
                failures.append(exc); stop.set()
        thread = threading.Thread(target=work, name='paceon-analysis')
        for sig in (signal.SIGINT, signal.SIGTERM):
            signal.signal(sig, lambda *_: stop.set())
        consumer.subscribe([args.ended_topic, args.reprocess_topic])
        thread.start()
        try:
            while not stop.is_set():
                record = consumer.poll(1)
                if record is None:
                    continue
                if record.error():
                    raise KafkaException(record.error())
                accept_record(spool, record, {args.ended_topic: 'run.ended', args.reprocess_topic: 'run.reprocess'})
                committed = consumer.commit(message=record, asynchronous=False)
                if any(part.error for part in committed or []):
                    raise OSError('Inbox committed locally but Kafka offset failed; replay is safe')
        finally:
            stop.set()
            consumer.close()
            thread.join()  # Keep the executor lock until calculation/delivery has stopped.
        if failures:
            raise RuntimeError('Analysis executor stopped') from failures[0]
    return 0

if __name__ == '__main__':
    raise SystemExit(main())
