from copy import deepcopy
import tempfile
import unittest
from unittest.mock import Mock

from app_samples import events, record
from paceon_contracts.app_result import build_event, validate_upload
from paceon_contracts.summary import InvalidSummary, SummaryConflict, canonical, flat_row, validate
from paceon_hadoop.storage import LocalStore
from paceon_hadoop.summary_lake import SummaryLake, manifest_path
from paceon_kafka.summary import consume_one
from samples import event as legacy_event


class AppResultTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.lake = SummaryLake(LocalStore(directory.name), contract_version=2)

    def test_native_payload_to_event_is_lossless_and_retry_stable(self):
        item = record()
        result = build_event(**item)
        self.assertEqual(result["app_result"], item["upload"])
        self.assertEqual(canonical(result), canonical(build_event(**item)))
        self.assertNotEqual(item["upload"]["sessionId"], result["session"]["session_uuid"])
        self.assertEqual(validate(result, result["session"]["session_uuid"].encode()), result)
        item["upload"]["distanceMeters"] = 0
        self.assertEqual(result["app_result"]["distanceMeters"], 3020.0)

    def test_nonfinal_fallback_must_not_be_uploaded(self):
        item = record()
        item["upload"]["isFinal"] = False
        with self.assertRaises(InvalidSummary):
            build_event(**item)

    def test_display_model_missing_native_fields_is_rejected(self):
        for field in ("sequence", "measuredAtEpochMs", "isFinal"):
            upload = record()["upload"]
            del upload[field]
            with self.subTest(field=field), self.assertRaises(InvalidSummary):
                validate_upload(upload)

    def test_missing_averages_remain_null_not_invented(self):
        result = build_event(**record(averages=False, dated=False))
        row = flat_row(result)
        for field in ("avg_hr_bpm", "avg_speed_mps", "avg_pace_sec_per_km", "started_at"):
            self.assertIsNone(row[field])
        for field in ("moving_time_s", "total_time_s", "max_bpm", "is_valid", "verdict", "splits"):
            self.assertNotIn(field, row)
            self.assertNotIn(field, result)

    def test_pace_units_and_distance_fraction_are_preserved(self):
        row = flat_row(build_event(**record()))
        self.assertEqual(row["avg_pace_sec_per_km"], 378.0)
        self.assertEqual(row["distance_m"], 3020.0)
        self.assertEqual(row["active_duration_s"], 1122)

    def test_wrong_session_binding_and_client_key_are_rejected(self):
        item = record()
        item["binding"]["client_session_id"] = "other"
        with self.assertRaises(InvalidSummary):
            build_event(**item)
        item = record()
        with self.assertRaises(InvalidSummary):
            validate(build_event(**item), item["upload"]["sessionId"].encode())

    def test_invalid_numbers_and_unknown_fields_are_rejected(self):
        for field, value in (("distanceMeters", float("nan")), ("distanceMeters", float("inf")),
                             ("distanceMeters", -1), ("sequence", 1.0), ("isFinal", 1),
                             ("averageHeartRateBpm", 0), ("activeDurationSeconds", True),
                             ("userId", 7)):
            upload = record()["upload"]
            upload[field] = value
            with self.subTest(field=field, value=value), self.assertRaises(InvalidSummary):
                validate_upload(upload)

    def test_backend_ids_and_timestamps_are_not_fabricated_or_coerced(self):
        for field, value in (("id", "201"), ("user_id", True),
                             ("started_at", "2026-09-13T08:00:00"), ("status", "RUNNING"),
                             ("ended_at", "2026-09-12T08:00:00+09:00")):
            item = record()
            item["binding"][field] = value
            with self.subTest(field=field), self.assertRaises(InvalidSummary):
                build_event(**item)

    def test_parquet_nulls_duplicate_and_reordered_revisions(self):
        results = [self.lake.ingest(e) for e in events()]
        self.assertEqual(results.count("stored"), 4)
        self.assertEqual(results.count("duplicate"), 1)
        for e in events():
            self.assertEqual(self.lake.read_commit(manifest_path(e))[0], e)

    def test_client_binding_cannot_change_on_later_revision(self):
        self.lake.ingest(build_event(**record()))
        item = record(revision=2)
        item["upload"]["sessionId"] = item["binding"]["client_session_id"] = "changed"
        with self.assertRaises(SummaryConflict):
            self.lake.ingest(build_event(**item))

    def test_same_revision_conflict_does_not_overwrite(self):
        e = build_event(**record())
        self.lake.ingest(e)
        changed = deepcopy(e)
        changed["app_result"]["distanceMeters"] += 1
        with self.assertRaises(SummaryConflict):
            self.lake.ingest(changed)
        self.assertEqual(self.lake.read_commit(manifest_path(e))[0], e)

    def test_legacy_event_is_valid_but_not_allowed_in_v2_consumer(self):
        e = legacy_event()
        validate(e)
        message, consumer = Mock(), Mock()
        message.error.return_value = None
        message.value.return_value = canonical(e)
        message.key.return_value = e["session"]["session_uuid"].encode()
        message.topic.return_value = "dev.run.summary.v2"
        message.partition.return_value = message.offset.return_value = 0
        consumer.commit.return_value = []
        self.assertEqual(consume_one(consumer, message, self.lake)["status"], "rejected_contract")
        self.assertEqual(self.lake.snapshot()[0], [])
        consumer.commit.assert_called_once()
