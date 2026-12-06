"""Existing dev Kafka/HDFS + injected boundary failures, fresh consumer recovery and real Spark.

Creates only unique dev topic/group and HDFS fixture paths. Never stops shared infrastructure.
"""

import argparse
import json
import os
from pathlib import Path
import time
from uuid import uuid4

from confluent_kafka import Consumer, TopicPartition, OFFSET_STORED
from confluent_kafka.admin import AdminClient, NewTopic
import pyarrow as pa
import pyarrow.parquet as pq

from paceon_contracts.summary import decode
from paceon_hadoop.storage import WebHDFSStore
from paceon_hadoop.summary_lake import SummaryLake
from paceon_kafka.operations import inspect_lag
from paceon_kafka.summary import consume_one, produce
from paceon_observability import Reporter
from paceon_spark.weekly import run_batch


class FailObjectPublish:
    def __init__(self, store):
        self.store = store

    def __getattr__(self, name):
        return getattr(self.store, name)

    def publish(self, path, body):
        if path.startswith("objects/"):
            raise OSError("Injected HDFS write failure")
        return self.store.publish(path, body)


class ExitBeforeCommit:
    def commit(self, **_):
        raise SystemExit("Injected exit after HDFS commit before Kafka commit")


def next_message(consumer):
    deadline = time.monotonic() + 20
    while time.monotonic() < deadline:
        message = consumer.poll(.5)
        if message is not None:
            if message.error():
                raise RuntimeError(str(message.error()))
            return message
    raise TimeoutError("Kafka fixture was not delivered")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bootstrap", default=os.getenv("KAFKA_BOOTSTRAP_SERVERS", "kafka:9092"))
    parser.add_argument("--webhdfs", default=os.getenv("WEBHDFS_URL", "http://namenode:9870"))
    parser.add_argument("--hdfs-uri", default="hdfs://namenode:9000")
    parser.add_argument("--evidence-root", type=Path)
    args = parser.parse_args()
    identifier = uuid4().hex
    topic, group = "dev.summary.recovery." + identifier, "paceon-recovery-" + identifier
    root = "/paceon/recovery-smoke/" + identifier
    store = WebHDFSStore(args.webhdfs, root=root)
    lake = SummaryLake(store, contract_version=2)
    reporter = Reporter("recovery_smoke")
    sample = Path(__file__).resolve().parents[1] / "samples/run-summary-v2.json"
    newest, old = decode(sample.read_bytes())[:2]
    admin = AdminClient({"bootstrap.servers": args.bootstrap})
    admin.create_topics([NewTopic(topic, num_partitions=1, replication_factor=1)])[topic].result(20)
    produce([newest, old, newest], args.bootstrap, topic)

    def fresh():
        consumer = Consumer({"bootstrap.servers": args.bootstrap, "group.id": group,
                             "auto.offset.reset": "earliest", "enable.auto.commit": False,
                             "enable.auto.offset.store": False})
        consumer.assign([TopicPartition(topic, 0, OFFSET_STORED)])
        return consumer

    consumer = fresh()
    try:
        message = next_message(consumer)
        assert message.offset() == 0
        try:
            consume_one(consumer, message, SummaryLake(FailObjectPublish(store), contract_version=2), reporter)
        except OSError:
            pass
        else:
            raise AssertionError("Expected injected storage failure")
        assert consumer.committed([TopicPartition(topic, 0)], timeout=5)[0].offset < 0
        assert lake.snapshot()[0] == []
    finally:
        consumer.close()

    consumer = fresh()
    try:
        message = next_message(consumer)
        assert message.offset() == 0
        try:
            consume_one(ExitBeforeCommit(), message, lake, reporter)
        except SystemExit:
            pass
        else:
            raise AssertionError("Expected injected process exit")
        assert len(lake.snapshot()[0]) == 1
        assert consumer.committed([TopicPartition(topic, 0)], timeout=5)[0].offset < 0
    finally:
        consumer.close()

    consumer = fresh()
    try:
        for offset, status in enumerate(("duplicate", "stored", "duplicate")):
            message = next_message(consumer)
            assert message.offset() == offset
            assert consume_one(consumer, message, lake, reporter)["status"] == status
        assert consumer.committed([TopicPartition(topic, 0)], timeout=5)[0].offset == 3
    finally:
        consumer.close()
    entries, fingerprint = lake.snapshot()
    assert len(entries) == 2
    lag = inspect_lag(args.bootstrap, topic, group)
    assert lag["total_lag_offsets"] == 0
    first = run_batch(store, hdfs_uri=args.hdfs_uri, contract_version=2)
    second = run_batch(store, hdfs_uri=args.hdfs_uri, contract_version=2)
    assert first["status"] == "committed" and second["status"] == "reused"
    assert first["output_manifest"] == second["output_manifest"]
    rows = []
    for item in second["files"]:
        rows.extend(pq.ParquetFile(pa.BufferReader(store.read(second["output_path"] + "/" + item["name"]))).read().to_pylist())
    assert len(rows) == 1 and rows[0]["final_observations"] == 1
    assert rows[0]["distance_m"] == newest["app_result"]["distanceMeters"]
    evidence = {"status": "passed", "id": identifier, "topic": topic, "group": group, "hdfs_root": root,
                "storage_failure_uncommitted": True, "exit_before_offset_uncommitted": True,
                "restart_offsets": [0, 1, 2], "committed_next_offset": 3, "committed_revisions": 2,
                "weekly_latest_sessions": second["latest_sessions"], "weekly_reused": True,
                "output_manifest": second["output_manifest"], "input_fingerprint": fingerprint,
                "lag": lag, "database_written": False, "failure_mode": "injected_client_boundaries"}
    if args.evidence_root:
        directory = args.evidence_root / identifier
        directory.mkdir(parents=True, exist_ok=False)
        (directory / "evidence.json").write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(evidence), flush=True)


if __name__ == "__main__":
    main()
