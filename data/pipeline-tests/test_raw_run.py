from copy import deepcopy
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock

from paceon_contracts.raw_run import (
    InvalidRawRun,
    RawRunConflict,
    build_run_ended_from_stream_end,
    build_run_raw,
    mobile_batch_to_model_batch,
    mobile_batch_to_upload,
    to_model_messages,
    unpack_mobile_batches,
    validate_mobile_batch,
    validate_mobile_stream_end,
    validate_run_ended,
    validate_run_reprocess,
    validate_run_report_ready,
    validate_run_raw,
)
from paceon_contracts.run_result import IncompleteAnalysis, project_run_report_result, project_run_result
from paceon_contracts.summary import canonical
from paceon_hadoop.raw_lake import RawRunLake
from paceon_hadoop.storage import LocalStore
from paceon_kafka.raw import _java_name_uuid, consume_one, validate_run_raw_headers


SAMPLE = Path(__file__).parent / "samples" / "run-metrics-batch-v2-sanitized.json"
RUN_ID = "11111111-1111-4111-8111-111111111111"


def batch():
    return json.loads(SAMPLE.read_text(encoding="utf-8"))


def raw_event():
    return build_run_raw(
        run_id=RUN_ID,
        run_session_id=42,
        user_id=7,
        batch=batch(),
        received_at="2026-09-15T09:00:04+09:00",
    )


def ended(total=4, last=4):
    event = {
        "event_id": "44444444-4444-4444-8444-444444444444",
        "event_version": 2,
        "run_id": RUN_ID,
        "user_id": 7,
        "ended_at": "2026-09-15T00:00:03Z",
        "last_sequence": last,
        "total_sample_count": total,
        "reason": "phone_ended",
    }
    return dict(validate_run_ended(event))


def split_events():
    source = batch()
    first_batch, second_batch = deepcopy(source), deepcopy(source)
    first_batch.update(
        batchId="66666666-6666-4666-8666-666666666666",
        sequenceEnd=2,
        sampleCount=2,
        samples=source["samples"][:2],
    )
    second_batch.update(
        batchId="88888888-8888-4888-8888-888888888888",
        sequenceStart=3,
        sampleCount=2,
        samples=source["samples"][2:],
    )
    return (
        build_run_raw(
            run_id=RUN_ID, run_session_id=42, user_id=7, batch=first_batch,
            received_at="2026-09-15T09:00:04+09:00",
        ),
        build_run_raw(
            run_id=RUN_ID, run_session_id=42, user_id=7, batch=second_batch,
            received_at="2026-09-15T09:00:05+09:00",
        ),
    )


def kafka_message(event):
    message = Mock()
    message.error.return_value = None
    message.value.return_value = canonical(event)
    message.key.return_value = event["run_id"].encode("ascii")
    message.topic.return_value = "run.raw"
    message.partition.return_value = 1
    message.offset.return_value = 12
    message.headers.return_value = [
        ("event_id", _java_name_uuid(f"run.raw:{event['run_id']}:{event['batch_id']}").encode()),
        ("trace_id", b"test-trace"),
        ("schema_version", b"1"),
    ]
    return message


class RawContractTest(unittest.TestCase):
    def test_real_mobile_shape_maps_without_dropping_location(self):
        source = validate_mobile_batch(batch(), run_id=RUN_ID, batch_id=batch()["batchId"])
        model_batch = mobile_batch_to_model_batch(source)
        event = raw_event()
        self.assertEqual((model_batch["sequence_start"], model_batch["sequence_end"]), (1, 4))
        self.assertEqual(model_batch["batch_id"], source["batchId"])
        self.assertEqual(event["user_id"], 7)
        self.assertEqual(event["run_session_id"], 42)
        self.assertEqual(event["received_at"], "2026-09-15T00:00:04Z")
        location = model_batch["messages"][0]["location"]
        self.assertEqual(location["sampled_at_ms"], 1789430400000)
        self.assertEqual(location["horizontal_accuracy_meters"], 5.0)
        self.assertEqual(model_batch["messages"][0]["heart_rate"]["provider"], "HEALTH_SERVICES")
        validate_run_raw(event, RUN_ID.encode("ascii"))

    def test_final_api_requires_nullable_sensor_keys_but_preserves_watch_state(self):
        source = batch()
        source["samples"][0]["state"] = "FUTURE_WATCH_STATE"
        validate_mobile_batch(source)
        del source["samples"][0]["location"]
        with self.assertRaises(InvalidRawRun):
            validate_mobile_batch(source)

    def test_final_api_max_batch_size_and_path_identity(self):
        source = batch()
        source["sampleCount"] = 61
        source["samples"] = [deepcopy(source["samples"][0]) for _ in range(61)]
        for sequence, sample in enumerate(source["samples"], start=1):
            sample["seq"] = sequence
        source["sequenceEnd"] = 61
        with self.assertRaises(InvalidRawRun):
            validate_mobile_batch(source)
        with self.assertRaises(InvalidRawRun):
            validate_mobile_batch(batch(), run_id="99999999-9999-4999-8999-999999999999")

    def test_stream_end_maps_to_provisional_kafka_metadata(self):
        marker = {"type": "RUN_METRICS_STREAM_ENDED", "schemaVersion": 2,
                  "clientRunId": RUN_ID, "totalSampleCount": 4, "lastSequence": 4}
        validate_mobile_stream_end(marker, run_id=RUN_ID)
        event = build_run_ended_from_stream_end(
            marker=marker, user_id=7, ended_at="2026-09-15T00:00:03Z",
            event_id="44444444-4444-4444-8444-444444444444",
        )
        self.assertEqual((event["total_sample_count"], event["last_sequence"]), (4, 4))

    def test_final_batches_unwrap_without_assuming_kafka_envelope(self):
        messages = unpack_mobile_batches(RUN_ID, [batch()], last_sequence=4, total_sample_count=4)
        self.assertEqual([message["sequence"] for message in messages], [1, 2, 3, 4])
        changed = batch()
        changed["batchId"] = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        changed["samples"][0]["state"] = "CHANGED"
        with self.assertRaises(RawRunConflict):
            unpack_mobile_batches(RUN_ID, [batch(), changed], last_sequence=4, total_sample_count=4)

    def test_phone_events_are_not_folded_into_raw_batch(self):
        with self.assertRaises(InvalidRawRun):
            mobile_batch_to_upload(batch(), [{"event_type": "SEGMENT_START"}])

    def test_model_boundary_maps_names_and_keeps_missing_hr_missing(self):
        messages = to_model_messages(raw_event())
        self.assertEqual(messages[0]["sessionId"], RUN_ID)
        self.assertEqual(messages[0]["heartRate"]["sampledAt"], 1789430400000)
        self.assertIsNone(messages[2]["heartRate"])
        self.assertNotIn("location", messages[0])

    def test_batch_count_gap_and_wrong_kafka_key_are_rejected(self):
        bad = batch()
        bad["samples"][1]["seq"] = 9
        with self.assertRaises(InvalidRawRun):
            validate_mobile_batch(bad)
        with self.assertRaises(InvalidRawRun):
            validate_run_raw(raw_event(), b"another-run")

    def test_backend_metadata_and_kafka_headers_are_bound_to_batch(self):
        event = raw_event()
        self.assertEqual(
            _java_name_uuid(f"run.raw:{event['run_id']}:{event['batch_id']}"),
            "6392a6bb-672d-3883-9a0a-4c580ba1ada4",
        )
        changed = deepcopy(event)
        changed["sample_count"] = 3
        with self.assertRaises(InvalidRawRun):
            validate_run_raw(changed)

        headers = kafka_message(event).headers()
        validate_run_raw_headers(headers, event)
        headers[0] = ("event_id", b"00000000-0000-0000-0000-000000000000")
        with self.assertRaises(InvalidRawRun):
            validate_run_raw_headers(headers, event)

    def test_invalid_backend_header_is_quarantined_before_offset_commit(self):
        consumer = Mock()
        consumer.commit.return_value = []
        message = kafka_message(raw_event())
        message.headers.return_value = [("schema_version", b"2")]
        with tempfile.TemporaryDirectory() as root:
            result = consume_one(consumer, message, RawRunLake(LocalStore(root)))
        self.assertEqual(result["status"], "rejected_contract")
        consumer.commit.assert_called_once()

    def test_reprocess_and_ready_events_share_run_key_and_integer_user(self):
        reprocess = {
            "event_id": "99999999-9999-4999-8999-999999999999", "event_version": 2, "run_id": RUN_ID,
            "reason": "algo_change", "requested_algo_version": "2026.09.15-1",
            "requested_at": "2026-09-15T00:20:00Z",
        }
        validate_run_reprocess(reprocess, RUN_ID.encode())
        ready = {
            "event_id": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa", "event_version": 2, "run_id": RUN_ID,
            "user_id": 7, "algo_version": "2026.09.15-1", "label": "대체로",
            "processed_at": "2026-09-15T00:21:00Z",
        }
        validate_run_report_ready(ready, RUN_ID.encode())
        reprocess["requested_algo_version"] = None
        with self.assertRaises(InvalidRawRun):
            validate_run_reprocess(reprocess)


class RawLakeTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.lake = RawRunLake(LocalStore(self.temp.name))

    def test_end_can_arrive_first_then_become_ready(self):
        first, second = split_events()
        status = self.lake.readiness(ended())
        self.assertEqual((status.ready, status.status, status.missing_ranges), (False, "WAITING_RAW", ((1, 4),)))
        self.assertEqual(self.lake.ingest(second), "stored")
        self.assertEqual(self.lake.readiness(ended()).missing_ranges, ((1, 2),))
        self.assertEqual(self.lake.ingest(first), "stored")
        ready = self.lake.readiness(ended())
        self.assertTrue(ready.ready)
        self.assertEqual([row["sequence"] for row in self.lake.assembled_messages(ended())], [1, 2, 3, 4])

    def test_chunk_replay_is_idempotent_and_changed_body_conflicts(self):
        event = raw_event()
        self.assertEqual(self.lake.ingest(event), "stored")
        self.assertEqual(self.lake.ingest(event), "duplicate")
        changed_batch = batch()
        changed_batch["samples"][0]["speed"]["metersPerSecond"] = 9.0
        changed = build_run_raw(
            run_id=RUN_ID, run_session_id=42, user_id=7, batch=changed_batch,
            received_at="2026-09-15T09:00:04+09:00",
        )
        with self.assertRaises(RawRunConflict):
            self.lake.ingest(changed)

    def test_run_owner_binding_includes_backend_session(self):
        self.lake.ingest(raw_event())
        changed = deepcopy(raw_event())
        changed["run_session_id"] = 43
        changed["batch_id"] = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        changed["raw_batch"]["batchId"] = changed["batch_id"]
        with self.assertRaises(RawRunConflict):
            self.lake.ingest(changed)

    def test_kafka_offset_follows_durable_commit(self):
        consumer = Mock()
        consumer.commit.return_value = []
        event = raw_event()
        result = consume_one(consumer, kafka_message(event), self.lake)
        self.assertEqual(result["status"], "stored")
        self.assertTrue(self.lake.readiness(ended()).ready)
        stored = self.lake.snapshot_run(RUN_ID)[0]
        self.assertEqual(stored["batch_id"], batch()["batchId"])
        self.assertEqual(stored["raw_batch"], batch())
        consumer.commit.assert_called_once()

    def test_storage_failure_keeps_offset(self):
        consumer = Mock()
        broken = Mock()
        broken.ingest.side_effect = OSError("HDFS unavailable")
        with self.assertRaises(OSError):
            consume_one(consumer, kafka_message(raw_event()), broken)
        consumer.commit.assert_not_called()

    def test_restart_finishes_manifest_after_object_was_durable(self):
        class FailFirstCommitStore(LocalStore):
            failed = False

            def publish(self, path, data):
                if path.startswith("commits/") and not self.failed:
                    self.failed = True
                    raise OSError("lost connection before manifest")
                return super().publish(path, data)

        store = FailFirstCommitStore(self.temp.name)
        with self.assertRaises(OSError):
            RawRunLake(store).ingest(raw_event())
        self.assertEqual(RawRunLake(LocalStore(self.temp.name)).ingest(raw_event()), "stored")
        self.assertTrue(RawRunLake(LocalStore(self.temp.name)).readiness(ended()).ready)

    def test_conflicting_sequence_across_different_chunks_is_quarantinable(self):
        first, second = split_events()
        overlap_batch = batch()
        overlap_batch.update(
            batchId="cccccccc-cccc-4ccc-8ccc-cccccccccccc",
            sequenceStart=2,
            sequenceEnd=3,
            sampleCount=2,
            samples=deepcopy(overlap_batch["samples"][1:3]),
        )
        overlap_batch["samples"][0]["distance"]["meters"] = 999.0
        overlap = build_run_raw(
            run_id=RUN_ID, run_session_id=42, user_id=7, batch=overlap_batch,
            received_at="2026-09-15T09:00:05+09:00",
        )
        self.lake.ingest(first)
        self.lake.ingest(overlap)
        self.lake.ingest(second)
        with self.assertRaises(RawRunConflict):
            self.lake.readiness(ended())

    def test_extra_sequence_is_terminal_even_when_expected_sequence_is_missing(self):
        self.lake.ingest(raw_event())
        # The marker expects 2..5: sequence 1 is terminally extra while 5 is
        # missing, so waiting for 5 alone can never make this input valid.
        status = self.lake.readiness(ended(total=4, last=5))
        self.assertEqual(status.status, "SEQUENCE_MISMATCH")


class RunResultProjectionTest(unittest.TestCase):
    def test_completed_output_maps_to_erd_without_db_access(self):
        output = {
            "analysis_status": "COMPLETED",
            "run_record": {
                "distance_m": 267.94,
                "elapsed_s": 150.2,
                "duration_s": 145.6,
                "avg_pace_sec_km": 546.4,
                "avg_hr": 137.5,
            },
            "report_json": {"data_notes": [], "verdict": {"label": "대체로"}},
        }
        row = project_run_result(run_session_id=42, model_output=output, processed_at="2026-09-15T09:10:00+09:00")
        self.assertEqual(row["run_session_id"], 42)
        self.assertEqual(row["distance_m"], 267.9)
        self.assertEqual(row["avg_hr_bpm"], 138)
        self.assertEqual(row["processed_at"], "2026-09-15T00:10:00Z")
        api_result = project_run_report_result(row)
        self.assertNotIn("run_session_id", api_result)
        self.assertNotIn("report_json", api_result)
        self.assertEqual(api_result["report"], output["report_json"])

    def test_partial_or_waiting_analysis_cannot_be_persisted_as_ready(self):
        for status in ("PARTIAL", "WAITING_CONTEXT", "FAILED"):
            with self.subTest(status=status), self.assertRaises(IncompleteAnalysis):
                project_run_result(run_session_id=42, model_output={"analysis_status": status},
                                   processed_at="2026-09-15T00:00:00Z")

    def test_unavailable_hr_capability_cannot_publish_hr_value(self):
        output = {
            "analysis_status": "COMPLETED",
            "capabilities": {"distance_pace": "COMPLETED", "heart_rate": "UNAVAILABLE"},
            "run_record": {"distance_m": 1000, "elapsed_s": 400, "duration_s": 390,
                           "avg_pace_sec_km": 390, "avg_hr": 140},
            "report_json": {"data_notes": ["hr_quality_none"]},
        }
        with self.assertRaises(ValueError):
            project_run_result(run_session_id=42, model_output=output, processed_at="2026-09-15T00:00:00Z")
        output["run_record"]["avg_hr"] = None
        row = project_run_result(run_session_id=42, model_output=output, processed_at="2026-09-15T00:00:00Z")
        self.assertIsNone(row["avg_hr_bpm"])
        api_result = project_run_report_result(row)
        self.assertIsNone(api_result["avg_hr_bpm"])


if __name__ == "__main__":
    unittest.main()
