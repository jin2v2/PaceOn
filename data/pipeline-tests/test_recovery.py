import json
from pathlib import Path
from types import SimpleNamespace
import tempfile
import unittest
from unittest.mock import Mock

from app_samples import events
from paceon_contracts.summary import canonical
from paceon_hadoop.storage import LocalStore
from paceon_hadoop.summary_lake import SummaryLake
from paceon_kafka.operations import lag_rows, report_statistics
from paceon_kafka.summary import consume_one
from paceon_observability import Reporter


def message(event):
    value = Mock()
    value.error.return_value = None
    value.value.return_value = canonical(event)
    value.key.return_value = event["session"]["session_uuid"].encode()
    value.topic.return_value = "dev.recovery"
    value.partition.return_value = 0
    value.offset.return_value = 7
    return value


class FailingStore(LocalStore):
    def __init__(self, root, operation, prefix, after=False):
        super().__init__(root)
        self.operation, self.prefix, self.after = operation, prefix, after
        self.failed = False

    def publish(self, path, data):
        fail = not self.failed and self.operation == "publish" and path.startswith(self.prefix)
        if fail:
            self.failed = True
            if not self.after:
                raise OSError("Injected storage outage")
        result = super().publish(path, data)
        if fail:
            raise OSError("Connection lost after durable publication")
        return result

    def read(self, path):
        if not self.failed and self.operation == "read" and path.startswith(self.prefix):
            self.failed = True
            raise OSError("Injected readback failure")
        return super().read(path)


class RecoveryTests(unittest.TestCase):
    def test_failure_at_each_durable_boundary_then_restart(self):
        event = events()[0]
        for operation, prefix, after in (("publish", "owners/", False), ("publish", "objects/", False),
                                         ("publish", "objects/", True), ("read", "objects/", False),
                                         ("publish", "commits/", False), ("publish", "commits/", True)):
            with self.subTest(operation=operation, prefix=prefix, after=after), tempfile.TemporaryDirectory() as root:
                consumer = Mock()
                consumer.commit.return_value = []
                logs = []
                reporter = Reporter("test_sink", logs.append)
                lake = SummaryLake(FailingStore(root, operation, prefix, after), contract_version=2)
                with self.assertRaises(OSError):
                    consume_one(consumer, message(event), lake, reporter)
                consumer.commit.assert_not_called()
                self.assertEqual(reporter.counts["offset_committed"], 0)
                # Fresh objects simulate restart, preserving the durable lake.
                restarted = SummaryLake(LocalStore(root), contract_version=2)
                result = consume_one(consumer, message(event), restarted, reporter)
                self.assertIn(result["status"], ("stored", "duplicate"))
                self.assertEqual(len(restarted.snapshot()[0]), 1)
                self.assertEqual(len(list(Path(root).glob("objects/**/*.parquet"))), 1)
                self.assertEqual(reporter.counts["offset_committed"], 1)

    def test_crash_after_lake_commit_before_offset_commit_is_duplicate_on_restart(self):
        with tempfile.TemporaryDirectory() as root:
            lake = SummaryLake(LocalStore(root), contract_version=2)
            event = events()[0]
            consumer = Mock()
            def crash(**_):
                self.assertEqual(len(lake.snapshot()[0]), 1)
                raise SystemExit("Simulated process exit before broker offset commit")
            consumer.commit.side_effect = crash
            with self.assertRaises(SystemExit):
                consume_one(consumer, message(event), lake)
            restarted = Mock()
            restarted.commit.return_value = []
            result = consume_one(restarted, message(event), SummaryLake(LocalStore(root), contract_version=2))
            self.assertEqual(result["status"], "duplicate")
            restarted.commit.assert_called_once_with(message=unittest.mock.ANY, asynchronous=False)
            self.assertEqual(len(lake.snapshot()[0]), 1)

    def test_broker_commit_failure_and_out_of_order_revision_recovery(self):
        with tempfile.TemporaryDirectory() as root:
            lake = SummaryLake(LocalStore(root), contract_version=2)
            consumer = Mock()
            consumer.commit.return_value = [SimpleNamespace(error="injected broker error")]
            reporter = Reporter("test_sink", lambda _: None)
            newest, old = events()[:2]
            with self.assertRaises(RuntimeError):
                consume_one(consumer, message(newest), lake, reporter)
            self.assertEqual(reporter.counts["lake_stored"], 1)
            self.assertEqual(reporter.counts["offset_committed"], 0)
            self.assertEqual(reporter.counts["offset_commit_failed"], 1)
            consumer.commit.return_value = []
            for event, status in ((newest, "duplicate"), (old, "stored"), (newest, "duplicate")):
                self.assertEqual(consume_one(consumer, message(event), lake, reporter)["status"], status)
            self.assertEqual(len(lake.snapshot()[0]), 2)

    def test_commit_arriving_during_snapshot_is_next_batch_input(self):
        with tempfile.TemporaryDirectory() as root:
            store = LocalStore(root)
            lake = SummaryLake(store)
            newest, old = events()[:2]
            lake.ingest(old)
            original_list = store.list
            injected = False
            def listing(path):
                nonlocal injected
                names = original_list(path)
                if path == "commits" and not injected:
                    injected = True
                    lake.ingest(newest)
                return names
            store.list = listing
            first, fingerprint = lake.snapshot()
            self.assertEqual(len(first), 1)
            self.assertEqual(len(lake.snapshot()[0]), 2)
            self.assertNotEqual(lake.snapshot()[1], fingerprint)

    def test_telemetry_does_not_log_payloads_or_control_commit(self):
        with tempfile.TemporaryDirectory() as root:
            consumer = Mock()
            consumer.commit.return_value = []
            logs = []
            reporter = Reporter("test_sink", logs.append)
            event = events()[0]
            lake = SummaryLake(LocalStore(root))
            consume_one(consumer, message(event), lake, reporter)
            text = "\n".join(logs)
            for secret in ("averageHeartRateBpm", "distanceMeters", event["session"]["session_uuid"]):
                self.assertNotIn(secret, text)
            broken = Reporter("test_sink", Mock(side_effect=OSError("logs unavailable")))
            self.assertEqual(consume_one(consumer, message(event), lake, broken)["status"], "duplicate")

    def test_broker_lag_distinguishes_missing_and_expired_offsets(self):
        consumer = Mock()
        consumer.committed.return_value = [SimpleNamespace(topic="dev.test", partition=i, error=None, offset=offset)
                                           for i, offset in enumerate((7, -1001, 1, 30, 20))]
        consumer.get_watermark_offsets.return_value = (5, 20)
        rows = lag_rows(consumer, [])
        self.assertEqual([row["lag_offsets"] for row in rows], [13, None, None, None, 0])
        self.assertEqual([row["state"] for row in rows], ["known", "uncommitted", "out_of_range", "out_of_range", "known"])
        consumer.commit.assert_not_called()
        consumer.subscribe.assert_not_called()

    def test_statistics_whitelist_and_unavailable(self):
        logs = []
        reporter = Reporter("test_sink", logs.append)
        report_statistics(json.dumps({"topics": {"dev.test": {"partitions": {
            "0": {"consumer_lag": 3, "payload": "do-not-log"}, "-1": {"consumer_lag": 10},
            "1": {"consumer_lag": -1}}}}}), reporter)
        self.assertEqual(reporter.counts["consumer_position_lag"], 1)
        self.assertNotIn("do-not-log", logs[0])
        report_statistics("broken", reporter)
        self.assertEqual(reporter.counts["statistics_unavailable"], 1)
