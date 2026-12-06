from copy import deepcopy
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock

from paceon_contracts.summary import InvalidSummary, SummaryConflict, canonical, decode, validate
from paceon_hadoop.storage import LocalStore
from paceon_hadoop.summary_lake import SummaryLake, manifest_path
from paceon_kafka.summary import consume_one
from samples import event, fixtures


class SummaryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.store = LocalStore(self.temp.name)
        self.lake = SummaryLake(self.store)

    def message(self, value, key=None):
        message = Mock()
        message.error.return_value = None
        message.value.return_value = canonical(value)
        message.key.return_value = key if key is not None else value["session"]["session_uuid"].encode()
        message.topic.return_value = "dev.run.summary.v1"
        message.partition.return_value = 0
        message.offset.return_value = 1
        return message

    def test_erd_summary_and_missing_heart_rate_round_trip(self):
        for e in (event(), event(102, hr=False)):
            self.lake.ingest(e)
            actual, _ = self.lake.read_commit(manifest_path(e))
            self.assertEqual(actual, e)

    def test_duplicate_and_out_of_order_revisions(self):
        outcomes = [self.lake.ingest(e) for e in fixtures()]
        self.assertEqual(outcomes.count("stored"), 8)
        self.assertEqual(outcomes.count("duplicate"), 2)
        entries, first = self.lake.snapshot()
        for e in reversed(fixtures()):
            self.assertEqual(self.lake.ingest(e), "duplicate")
        self.assertEqual(len(entries), 8)
        self.assertEqual(self.lake.snapshot()[1], first)

    def test_conflicting_revision_is_not_overwritten(self):
        e = event()
        self.lake.ingest(e)
        changed = deepcopy(e)
        changed["summary"]["distance_m"] += 1
        with self.assertRaises(SummaryConflict):
            self.lake.ingest(changed)
        self.assertEqual(self.lake.read_commit(manifest_path(e))[0], e)

    def test_owner_and_internal_id_cannot_change(self):
        self.lake.ingest(event())
        for key, value in (("user_id", 8), ("id", 900)):
            changed = event(revision=2)
            changed["session"][key] = value
            with self.assertRaises(SummaryConflict):
                self.lake.ingest(changed)

    def test_changed_external_uuid_with_same_internal_id_is_conflict(self):
        self.lake.ingest(event())
        e = event(102)
        e["session"]["id"] = 101
        with self.assertRaises(SummaryConflict):
            self.lake.ingest(e)

    def test_numeric_ids_and_offset_timestamps_required(self):
        for field, bad in (("user_id", "7"), ("id", True), ("started_at", 1789000000000),
                           ("ended_at", "2026-09-13T10:00:00")):
            e = event()
            e["session"][field] = bad
            with self.subTest(field=field), self.assertRaises(InvalidSummary):
                validate(e)

    def test_no_raw_heart_rate_or_unknown_fields(self):
        e = event()
        e["messages"] = [{"heartRate": 145}]
        with self.assertRaises(InvalidSummary):
            validate(e)

    def test_float_revision_and_malformed_offset_are_rejected(self):
        e = event()
        e["revision"] = 1.0
        with self.assertRaises(InvalidSummary):
            validate(e)
        e = event()
        e["session"]["started_at"] = "2026-09-07T10:00:00+0900"
        with self.assertRaises(InvalidSummary):
            validate(e)

    def test_motion_time_and_duplicate_splits_rejected(self):
        e = event(moving=2000, total=1900)
        with self.assertRaises(InvalidSummary):
            validate(e)
        e = fixtures()[0]
        e["splits"].append(deepcopy(e["splits"][0]))
        with self.assertRaises(InvalidSummary):
            validate(e)

    def test_duplicate_json_keys_and_nonfinite_rejected(self):
        for payload in (b'{"a":1,"a":2}', b'{"a":NaN}'):
            with self.assertRaises(InvalidSummary):
                decode(payload)

    def test_uncommitted_object_never_enters_snapshot(self):
        self.store.publish("objects/orphan.parquet", b"unfinished")
        self.assertEqual(self.lake.snapshot()[0], [])

    def test_corrupt_parquet_prevents_read_and_replay_ack(self):
        e = event()
        self.lake.ingest(e)
        _, manifest = self.lake.read_commit(manifest_path(e))
        (Path(self.temp.name) / manifest["parquet_path"]).write_bytes(b"corrupted")
        consumer = Mock()
        with self.assertRaises(ValueError):
            consume_one(consumer, self.message(e), self.lake)
        consumer.commit.assert_not_called()

    def test_storage_failure_never_commits_kafka_offset(self):
        self.lake.ingest = Mock(side_effect=OSError("storage offline"))
        consumer = Mock()
        with self.assertRaises(OSError):
            consume_one(consumer, self.message(event()), self.lake)
        consumer.commit.assert_not_called()

    def test_wrong_key_is_durably_rejected_before_commit(self):
        consumer = Mock()
        consumer.commit.return_value = []
        result = consume_one(consumer, self.message(event(), b"wrong-session"), self.lake)
        self.assertEqual(result["status"], "rejected_contract")
        self.assertEqual(len(self.store.list("rejected")), 1)
        consumer.commit.assert_called_once()
        self.assertEqual(self.lake.snapshot()[0], [])

    def test_rejection_storage_failure_does_not_commit(self):
        self.store.publish = Mock(side_effect=OSError("offline"))
        consumer = Mock()
        with self.assertRaises(OSError):
            consume_one(consumer, self.message(event(), b"wrong-session"), self.lake)
        consumer.commit.assert_not_called()

    def test_success_commits_only_after_readable_manifest(self):
        consumer = Mock()
        consumer.commit.side_effect = lambda **kwargs: self.assertEqual(len(self.lake.snapshot()[0]), 1)
        result = consume_one(consumer, self.message(event()), self.lake)
        self.assertEqual(result["status"], "stored")


if __name__ == "__main__":
    unittest.main()
