"""Kafka run.raw v2 sink. Broker offsets follow the durable HDFS manifest."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import signal
import time
from uuid import UUID

from paceon_contracts.raw_run import InvalidRawRun, RawRunConflict, decode_event, validate_run_raw
from paceon_contracts.summary import canonical, sha256
from paceon_hadoop.raw_lake import RawRunLake
from paceon_hadoop.storage import LocalStore, WebHDFSStore
from paceon_observability import Reporter

MAX_EVENT_BYTES = 5_000_000


def _java_name_uuid(value: str) -> str:
    """Match ``UUID.nameUUIDFromBytes`` used by the backend publisher."""
    digest = bytearray(hashlib.md5(value.encode("utf-8")).digest())
    digest[6] = (digest[6] & 0x0F) | 0x30
    digest[8] = (digest[8] & 0x3F) | 0x80
    return str(UUID(bytes=bytes(digest)))


def validate_run_raw_headers(headers, event):
    values = {}
    for name, raw_value in headers or ():
        if name in values or raw_value is None:
            raise InvalidRawRun("Duplicate or empty Kafka header")
        try:
            values[name] = raw_value.decode("utf-8")
        except (UnicodeError, AttributeError) as exc:
            raise InvalidRawRun("Kafka header must be UTF-8 bytes") from exc
    required = {"event_id", "trace_id", "schema_version"}
    if not required.issubset(values):
        raise InvalidRawRun("Missing run.raw Kafka header")
    if values["schema_version"] != "1" or not values["trace_id"].strip():
        raise InvalidRawRun("Invalid run.raw Kafka headers")
    expected = _java_name_uuid(f"run.raw:{event['run_id']}:{event['batch_id']}")
    if values["event_id"] != expected:
        raise InvalidRawRun("run.raw event_id header differs from payload identity")
    return values


def make_store():
    local = os.getenv("RAW_LOCAL_ROOT")
    if local:
        return LocalStore(local)
    return WebHDFSStore(
        os.getenv("WEBHDFS_URL", "http://namenode:9870"),
        root=os.getenv("RAW_HDFS_ROOT", "/paceon/raw-v2"),
        user=os.getenv("HDFS_USER", "hadoop"),
        timeout=20,
    )


def consume_one(consumer, message, lake: RawRunLake, reporter=None):
    started = time.monotonic()
    if message.error():
        raise RuntimeError(str(message.error()))
    payload = message.value()
    source = {"topic": message.topic(), "partition": message.partition(), "offset": message.offset()}
    try:
        if not payload or len(payload) > MAX_EVENT_BYTES or message.key() is None:
            raise InvalidRawRun("Invalid event size or missing key")
        event = validate_run_raw(decode_event(payload), message.key())
        validate_run_raw_headers(message.headers(), event)
        status = lake.ingest(event)
    except (InvalidRawRun, RawRunConflict) as exc:
        status = "rejected_contract" if isinstance(exc, InvalidRawRun) else "rejected_conflict"
        rejection = {**source, "reason": status, "payload_sha256": sha256(payload or b"")}
        path = f"rejected/{sha256(canonical(source))}.json"
        encoded = canonical(rejection)
        if not lake.store.publish(path, encoded) and lake.store.read(path) != encoded:
            raise RawRunConflict("Rejection record differs")
    if reporter:
        reporter.emit("lake_" + status, **source)
    try:
        committed = consumer.commit(message=message, asynchronous=False)
        if committed and any(partition.error for partition in committed):
            raise RuntimeError("run.raw offset commit failed")
    except Exception as exc:
        if reporter:
            reporter.emit("offset_commit_failed", **source, error_type=type(exc).__name__)
        raise
    if reporter:
        reporter.emit("offset_committed", **source, status=status,
                      elapsed_ms=round((time.monotonic() - started) * 1000))
    return {**source, "status": status}


def consume(bootstrap: str, topic: str, group: str, lake: RawRunLake):
    from confluent_kafka import Consumer
    from .operations import report_statistics

    reporter = Reporter("kafka_raw_sink")
    consumer = Consumer(
        {
            "bootstrap.servers": bootstrap,
            "group.id": group,
            "auto.offset.reset": "earliest",
            "enable.auto.commit": False,
            "enable.auto.offset.store": False,
            "allow.auto.create.topics": False,
            "statistics.interval.ms": 15000,
            "stats_cb": lambda payload: report_statistics(payload, reporter),
        }
    )
    stopping = False

    def stop(_signum, _frame):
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
    parser = argparse.ArgumentParser(description="PaceOn run.raw v2 Kafka -> HDFS sink")
    parser.add_argument("--bootstrap", default=os.getenv("KAFKA_BOOTSTRAP_SERVERS", "localhost:19092"))
    parser.add_argument("--topic", default=os.getenv("RAW_TOPIC", "run.raw"))
    parser.add_argument("--group", default=os.getenv("RAW_GROUP", "paceon-raw-lake-v2"))
    args = parser.parse_args()
    consume(args.bootstrap, args.topic, args.group, RawRunLake(make_store()))


if __name__ == "__main__":
    main()
