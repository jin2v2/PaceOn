"""Summary Kafka producer/consumer. Offsets follow durable lake publication."""

import argparse
import json
import os
from pathlib import Path
import signal
import time

from paceon_contracts.summary import (
    InvalidSummary, SummaryConflict, MAX_EVENT_BYTES, canonical, decode, sha256, validate,
)
from paceon_hadoop.storage import WebHDFSStore, LocalStore
from paceon_hadoop.summary_lake import SummaryLake
from paceon_observability import Reporter


def make_store():
    local = os.getenv("SUMMARY_LOCAL_ROOT")
    if local:
        return LocalStore(local)
    return WebHDFSStore(os.getenv("WEBHDFS_URL", "http://namenode:9870"),
                        root=os.getenv("SUMMARY_HDFS_ROOT", "/paceon/summary-v1"),
                        user=os.getenv("HDFS_USER", "hadoop"), timeout=10)


def produce(events, bootstrap, topic):
    from confluent_kafka import Producer
    # Validate the whole file before publishing any of it.
    events = [validate(event) for event in events]
    producer = Producer({"bootstrap.servers": bootstrap, "enable.idempotence": True,
                         "delivery.timeout.ms": 60000})
    errors = []
    def delivered(error, message):
        if error is not None:
            errors.append(str(error))
    for event in events:
        producer.produce(topic, key=event["session"]["session_uuid"].encode("ascii"),
                         value=canonical(event), on_delivery=delivered)
        producer.poll(0)
    remaining = producer.flush(65)
    if remaining or errors:
        raise RuntimeError("Summary delivery failed; replay the same event file")
    return len(events)


def _consume_one(consumer, message, lake, reporter):
    if message.error():
        raise RuntimeError(str(message.error()))
    payload = message.value()
    source = {"topic": message.topic(), "partition": message.partition(), "offset": message.offset()}
    try:
        if not payload or len(payload) > MAX_EVENT_BYTES or message.key() is None:
            raise InvalidSummary("Invalid event size or missing key")
        event = validate(decode(payload), message.key())
        status = lake.ingest(event)
    except (InvalidSummary, SummaryConflict) as exc:
        status = "rejected_contract" if isinstance(exc, InvalidSummary) else "rejected_conflict"
        rejection = {**source, "reason": status, "payload_sha256": sha256(payload or b"")}
        # Persist transport metadata, not malformed/unapproved health payloads.
        path = f"rejected/{sha256(canonical(source))}.json"
        record = canonical(rejection)
        if not lake.store.publish(path, record) and lake.store.read(path) != record:
            raise SummaryConflict("Rejection record differs")
    # Storage exceptions escape: never commit a message whose durable effect is unknown.
    if reporter:
        reporter.emit("lake_" + status, **source)
    try:
        committed = consumer.commit(message=message, asynchronous=False)
        if committed and any(partition.error for partition in committed):
            raise RuntimeError("Summary offset commit failed")
    except Exception as exc:
        if reporter:
            reporter.emit("offset_commit_failed", **source, error_type=type(exc).__name__)
        raise
    return {**source, "status": status}


def consume_one(consumer, message, lake, reporter=None):
    started = time.monotonic()
    if reporter:
        reporter.emit("received")
    try:
        result = _consume_one(consumer, message, lake, reporter)
        if reporter:
            reporter.emit("offset_committed", **result, elapsed_ms=round((time.monotonic() - started) * 1000))
        return result
    except Exception as exc:
        if reporter:
            reporter.emit("processing_failed", error_type=type(exc).__name__,
                          elapsed_ms=round((time.monotonic() - started) * 1000))
        raise


def consume(bootstrap, topic, group, lake):
    from confluent_kafka import Consumer
    from .operations import report_statistics
    reporter = Reporter("kafka_summary_sink")
    consumer = Consumer({"bootstrap.servers": bootstrap, "group.id": group,
                         "auto.offset.reset": "earliest", "enable.auto.commit": False,
                         "enable.auto.offset.store": False, "allow.auto.create.topics": False,
                         "statistics.interval.ms": 15000,
                         "stats_cb": lambda payload: report_statistics(payload, reporter)})
    stopping = False
    def stop(signum, frame):
        nonlocal stopping
        stopping = True
    signal.signal(signal.SIGINT, stop)
    signal.signal(signal.SIGTERM, stop)
    try:
        reporter.emit("started", topic=topic, group=group)
        consumer.subscribe([topic])
        while not stopping:
            message = consumer.poll(1)
            if message is not None:
                print(json.dumps(consume_one(consumer, message, lake, reporter)), flush=True)
    finally:
        consumer.close()
        reporter.emit("stopped")


def main():
    parser = argparse.ArgumentParser(description="Local summary pipeline; backend contract review pending")
    parser.add_argument("--bootstrap", default=os.getenv("KAFKA_BOOTSTRAP_SERVERS", "localhost:19092"))
    parser.add_argument("--topic", default=os.getenv("SUMMARY_TOPIC", "dev.run.summary.v1"))
    commands = parser.add_subparsers(dest="command", required=True)
    producer = commands.add_parser("produce")
    producer.add_argument("file", type=Path, help="JSON array of immutable summary events")
    consumer = commands.add_parser("consume")
    consumer.add_argument("--group", default=os.getenv("SUMMARY_GROUP", "paceon-summary-v1"))
    commands.add_parser("snapshot")
    lag = commands.add_parser("lag", help="Read broker committed offsets and watermarks; never consume/commit")
    lag.add_argument("--group", default=os.getenv("SUMMARY_GROUP", "paceon-summary-v1"))
    args = parser.parse_args()
    if args.command == "produce":
        events = decode(args.file.read_bytes())
        if not isinstance(events, list):
            parser.error("Input file must be an array")
        print(json.dumps({"published": produce(events, args.bootstrap, args.topic)}))
    elif args.command == "consume":
        consume(args.bootstrap, args.topic, args.group,
                SummaryLake(make_store(), contract_version=int(os.getenv("SUMMARY_VERSION", "1"))))
    elif args.command == "lag":
        from .operations import inspect_lag
        print(json.dumps(inspect_lag(args.bootstrap, args.topic, args.group)))
    else:
        entries, fingerprint = SummaryLake(make_store()).snapshot()
        print(json.dumps({"committed_revisions": len(entries), "input_fingerprint": fingerprint}))


if __name__ == "__main__":
    main()
