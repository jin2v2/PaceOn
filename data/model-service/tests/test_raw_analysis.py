import copy
import json
from pathlib import Path
import unittest

from paceon_contracts.raw_run import backend_batch, build_run_raw
from paceon_contracts.summary import canonical, decode
from paceon_model_service.raw_analysis import analyze_raw_request
from paceon_model_service.raw_fixture import request_fixture


class RawAnalysisServiceTest(unittest.TestCase):
    def test_complete_raw_run_reaches_model_and_erd_projection(self):
        request = request_fixture()
        body = canonical(request)
        first = analyze_raw_request(body)
        self.assertEqual(first, analyze_raw_request(body))
        result = decode(first)
        self.assertEqual(result["analysis_status"], "COMPLETED")
        self.assertEqual(result["result_row"]["run_session_id"], 42)
        self.assertEqual(result["result_row"]["distance_m"], 7.5)
        self.assertEqual(result["capabilities"]["heart_rate"], "COMPLETED")
        self.assertIsNotNone(result["result_row"]["avg_hr_bpm"])

    def test_missing_heart_rate_is_not_marked_complete(self):
        request = request_fixture()
        event = request["batches"][0]
        batch = copy.deepcopy(backend_batch(event))
        for sample in batch["samples"]:
            sample["heartRate"] = None
        request["batches"][0] = build_run_raw(
            run_id=request["run_id"], run_session_id=request["run_session_id"],
            user_id=request["user_id"], batch=batch, received_at=event["received_at"],
        )
        result = decode(analyze_raw_request(canonical(request)))
        self.assertEqual(result["capabilities"]["heart_rate"], "UNAVAILABLE")
        self.assertIsNone(result["result_row"]["avg_hr_bpm"])

    def test_chunk_arrival_order_keeps_same_input_fingerprint(self):
        request = request_fixture()
        original = request["batches"][0]
        source = backend_batch(original)
        first_batch, second_batch = copy.deepcopy(source), copy.deepcopy(source)
        first_batch.update(
            batchId="77777777-7777-4777-8777-777777777777",
            sequenceEnd=2,
            sampleCount=2,
            samples=source["samples"][:2],
        )
        second_batch.update(
            batchId="55555555-5555-4555-8555-555555555555",
            sequenceStart=3,
            sampleCount=2,
            samples=source["samples"][2:],
        )
        request["batches"] = [
            build_run_raw(
                run_id=request["run_id"], run_session_id=request["run_session_id"],
                user_id=request["user_id"], batch=first_batch,
                received_at=original["received_at"],
            ),
            build_run_raw(
                run_id=request["run_id"], run_session_id=request["run_session_id"],
                user_id=request["user_id"], batch=second_batch,
                received_at=original["received_at"],
            ),
        ]
        forward = decode(analyze_raw_request(canonical(request)))
        request["batches"].reverse()
        backward = decode(analyze_raw_request(canonical(request)))
        self.assertEqual(forward["analysis_status"], "COMPLETED")
        self.assertEqual(forward["input_fingerprint"], backward["input_fingerprint"])
        self.assertEqual(forward["result_row"], backward["result_row"])

    def test_final_http_batch_can_reach_same_model_boundary_before_kafka_is_final(self):
        request = request_fixture()
        sample = Path(__file__).parents[2] / "pipeline-tests" / "samples" / "run-metrics-batch-v2-sanitized.json"
        request["input_kind"] = "RUN_METRICS_BATCH_V2"
        request["batches"] = [json.loads(sample.read_text(encoding="utf-8"))]
        result = decode(analyze_raw_request(canonical(request)))
        self.assertEqual(result["input_kind"], "RUN_METRICS_BATCH_V2")
        self.assertEqual(result["analysis_status"], "COMPLETED")
        self.assertEqual(result["result_row"]["distance_m"], 7.5)

    def test_missing_trusted_context_waits_without_result(self):
        request = request_fixture()
        request["context"] = None
        response = decode(analyze_raw_request(canonical(request)))
        self.assertEqual(response["analysis_status"], "WAITING_CONTEXT")
        self.assertIsNone(response["result_row"])

    def test_gap_foreign_identity_and_incomplete_state_are_rejected(self):
        request = request_fixture()
        request["ended"]["total_sample_count"] = 5
        with self.assertRaises(ValueError):
            analyze_raw_request(canonical(request))
        request = request_fixture()
        request["batches"][0]["user_id"] = 8
        with self.assertRaises(ValueError):
            analyze_raw_request(canonical(request))
        request = request_fixture()
        del request["context"]["runner_state"]["hrmax"]
        with self.assertRaises(ValueError):
            analyze_raw_request(canonical(request))


if __name__ == "__main__":
    unittest.main()
