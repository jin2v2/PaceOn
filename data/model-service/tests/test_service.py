import copy
import http.client
from http.server import ThreadingHTTPServer
from pathlib import Path
import threading
import unittest
from unittest.mock import patch

from paceon_contracts.summary import canonical, decode, sha256
from paceon_model_service.server import ENDPOINT, Handler, analyze_request
from running_model.summary import SummaryInput, analyze_summary


class SummaryServiceTest(unittest.TestCase):
    def setUp(self):
        self.events = decode((Path(__file__).resolve().parents[2] /
                              "pipeline-tests/samples/run-summary-v2.json").read_bytes())
        event = self.events[0]
        self.request = {
            "protocol_version": 1, "input_kind": "APP_SUMMARY_V2", "run_id": "fixture-run-201",
            "user_id": "fixture-user-7", "input_revision": event["revision"],
            "session_uuid": event["session"]["session_uuid"], "run_session_id": event["session"]["id"],
            "summary_user_id": event["session"]["user_id"],
            "payload_json": canonical(event).decode(), "payload_sha256": sha256(canonical(event)),
        }

    def test_real_model_summary_preserves_reported_values_and_is_deterministic(self):
        body = canonical(self.request)
        with patch("running_model.pipeline.process_run_full", side_effect=AssertionError("No full inference")):
            first = analyze_request(body)
            self.assertEqual(first, analyze_request(body))
        fixtures = Path(__file__).resolve().parents[1] / "fixtures"
        self.assertEqual(body, (fixtures / "summary-request.json").read_bytes())
        self.assertEqual(first, (fixtures / "summary-response.json").read_bytes())
        result = decode(first)
        self.assertEqual(result["request_sha256"], sha256(body))
        self.assertEqual(result["status"], "SUMMARY_ONLY")
        report = result["report"]
        self.assertEqual(report["reported_avg_pace_sec_per_km"], 378)
        self.assertAlmostEqual(report["pace_from_active_time_sec_per_km"], 1122 / 3.02)
        self.assertEqual(len(report["unavailable"]), 3)
        self.assertNotIn("runner_state_current", report)

    def test_every_existing_summary_revision_and_nulls(self):
        for event in self.events:
            request = dict(self.request, input_revision=event["revision"], session_uuid=event["session"]["session_uuid"],
                           run_session_id=event["session"]["id"], summary_user_id=event["session"]["user_id"],
                           payload_json=canonical(event).decode(), payload_sha256=sha256(canonical(event)))
            report = decode(analyze_request(canonical(request)))["report"]
            self.assertEqual(report["reported_avg_hr_bpm"], event["app_result"]["averageHeartRateBpm"])

    def test_zero_distance_or_time_does_not_invent_pace_or_hr(self):
        for distance, duration in ((0, 100), (100, 0), (0, 0), (1e-320, 100)):
            report = analyze_summary(SummaryInput(distance, duration, None, None, None))
            self.assertIsNone(report["pace_from_active_time_sec_per_km"])
            self.assertIsNone(report["reported_avg_hr_bpm"])
            self.assertIsNone(report["reported_avg_pace_sec_per_km"])

    def test_invalid_numbers(self):
        for number in (-1, float("nan"), float("inf"), True):
            with self.assertRaises(ValueError):
                analyze_summary(SummaryInput(number, 100, None, None, None))

    def test_request_identity_revision_and_checksum(self):
        for field, value in (("input_revision", 99), ("summary_user_id", 99), ("run_session_id", True),
                             ("session_uuid", "wrong"), ("payload_sha256", "0" * 64),
                             ("protocol_version", True), ("input_kind", "FULL_RUN")):
            with self.subTest(field=field), self.assertRaises(ValueError):
                analyze_request(canonical(dict(self.request, **{field: value})))

    def test_original_payload_bytes_not_reserialized_before_checksum(self):
        raw = " " + self.request["payload_json"] + "\n"
        request = dict(self.request, payload_json=raw, payload_sha256=sha256(raw.encode()))
        self.assertEqual(decode(analyze_request(canonical(request)))["payload_sha256"], sha256(raw.encode()))

    def test_strict_json_and_extra_fields(self):
        for body in (b'{"protocol_version":1,"protocol_version":1}', b'NaN', b'{} {}',
                     canonical(dict(self.request, unexpected=True))):
            with self.assertRaises(ValueError):
                analyze_request(body)

    def test_invalid_embedded_app_summary(self):
        event = copy.deepcopy(self.events[0])
        event["app_result"]["isFinal"] = False
        raw = canonical(event)
        with self.assertRaises(ValueError):
            analyze_request(canonical(dict(self.request, payload_json=raw.decode(), payload_sha256=sha256(raw))))

    def test_http_round_trip_errors_and_size_limit(self):
        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        thread = threading.Thread(target=server.serve_forever)
        thread.start()
        try:
            for path, body, headers, status in (
                (ENDPOINT, canonical(self.request), {"Content-Type": "application/json"}, 200),
                (ENDPOINT, b'{}', {"Content-Type": "application/json"}, 400),
                (ENDPOINT, b'', {"Content-Length": "2000001", "Content-Type": "application/json"}, 400),
                ("/other", b'{}', {}, 404),
            ):
                with self.subTest(path=path, status=status):
                    connection = http.client.HTTPConnection("127.0.0.1", server.server_port, timeout=5)
                    connection.request("POST", path, body, headers)
                    response = connection.getresponse()
                    self.assertEqual(response.status, status)
                    response.read()
                    connection.close()
        finally:
            server.shutdown()
            server.server_close()
            thread.join()


if __name__ == "__main__":
    unittest.main()
