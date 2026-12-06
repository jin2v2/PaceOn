import copy
from dataclasses import replace
import http.client
import threading
import unittest
from unittest.mock import Mock, patch

from paceon_contracts.summary import canonical, decode
from paceon_model_service.context_wire import decode_typed
from paceon_model_service.prescription_api import build_prescription, ModelApiError
from paceon_model_service.server import Handler, create_server
from paceon_model_service.service_analysis import SERVICE_ENDPOINT
from paceon_model_service.service_fixture import request_fixture as service_request_fixture
from paceon_model_service.test_status import public_state
from running_model.fixtures import RUNNER_A_PROFILE, runner_a_tests
from running_model.pipeline import initial_state_output
from running_model.schemas import Prescription


def request_fixture():
    profile = replace(RUNNER_A_PROFILE, user_id="7")
    tests = [replace(run, user_id="7") for run in runner_a_tests()]
    current = initial_state_output(profile, tests).current
    return dict(request_id="00000000-0000-4000-8000-000000000007", user_id=7,
                requested_zone="Z2", available_min=30,
                profile=dict(birth_year=1995, height_cm=175, weight_kg=70, heart_rate_consent=True),
                runner_state=public_state(current.to_row(), 7, "READY")["state_json"])


class PrescriptionTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.request = request_fixture()

    def test_all_zones_preserve_total_time_and_replayable_exact_context(self):
        for zone in ("Z1", "Z2", "Z3", "Z4", "Z5"):
            for minutes in (1, 9, 30, 60, 90, 240):
                request = dict(self.request, requested_zone=zone, available_min=minutes)
                data = build_prescription(request)["data"]
                self.assertEqual(data, build_prescription(request)["data"])
                self.assertEqual(zone, data["requested_zone"])
                self.assertGreater(data["target_distance_m"], 0)
                self.assertLessEqual(sum(s["duration_s"] for s in data["segments"]), minutes * 60)
                self.assertTrue(all(s["duration_s"] >= 1 and s["target_pace_sec_per_km"] > 0 for s in data["segments"]))
                self.assertTrue(all(s["segment_type"] in ("WU", "E", "M", "T", "I", "JOG", "CD") for s in data["segments"]))
                plan = decode_typed(Prescription, data["model_context"])
                self.assertIsNone(plan.prescription_id)
                self.assertIsNone(plan.created_at)
                self.assertEqual("7", plan.user_id)
                self.assertEqual(len(data["segments"]), len(plan.segments))
                self.assertEqual(plan.zone.value, data["built_zone"])

    def test_short_intense_request_uses_existing_model_fallback(self):
        data = build_prescription(dict(self.request, requested_zone="Z5", available_min=9))["data"]
        self.assertEqual("Z2", data["built_zone"])
        self.assertTrue(data["flags"])

    def test_state_values_are_required_and_never_guessed(self):
        for key in ("vdot", "hrmax", "longest_30d_km", "weekly_km_prev", "weekly_km_cur", "confidence"):
            request = copy.deepcopy(self.request)
            del request["runner_state"][key]
            with self.assertRaises(ModelApiError) as error:
                build_prescription(request)
            self.assertEqual((422, "RUNNER_STATE_NOT_READY"), (error.exception.status, error.exception.code))

    def test_foreign_state_and_wrong_numeric_types_rejected(self):
        request = copy.deepcopy(self.request)
        request["runner_state"]["user_id"] = "8"
        with self.assertRaises(ModelApiError) as error:
            build_prescription(request)
        self.assertEqual("STATE_OWNER_MISMATCH", error.exception.code)
        for key, value in (("available_min", True), ("available_min", 241), ("user_id", False), ("requested_zone", "Z9")):
            with self.assertRaises(ModelApiError):
                build_prescription(dict(self.request, **{key: value}))
        for value in (True, float("nan"), float("inf"), -1):
            request = copy.deepcopy(self.request)
            request["runner_state"]["vdot"] = value
            with self.assertRaises(ModelApiError):
                build_prescription(request)

    def test_missing_state_and_revoked_consent_are_business_errors(self):
        request = copy.deepcopy(self.request)
        request["runner_state"] = None
        with self.assertRaises(ModelApiError) as error:
            build_prescription(request)
        self.assertEqual(422, error.exception.status)
        request = copy.deepcopy(self.request)
        request["profile"]["heart_rate_consent"] = False
        with self.assertRaises(ModelApiError) as error:
            build_prescription(request)
        self.assertEqual("HEART_RATE_CONSENT_REQUIRED", error.exception.code)


class ModelHttpTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.token = "local-isolated-model-test-token-123456789"
        cls.server = create_server(port=0, service_token=cls.token)
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.body = canonical(request_fixture())
        cls.service_body = canonical(service_request_fixture(daily=True))

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(5)

    def call(self, method, path, body=None, token=True):
        connection = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=10)
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + self.token
        try:
            connection.request(method, path, body, headers)
            response = connection.getresponse()
            return response.status, decode(response.read())
        finally:
            connection.close()

    def test_real_http_contract_and_health(self):
        status, result = self.call("POST", "/internal/model/prescriptions/build", self.body)
        self.assertEqual(200, status)
        self.assertIn("segments", result["data"])
        self.assertEqual((200, {"status": "UP", "model_loaded": True}), self.call("GET", "/internal/health"))

    def test_authentication_and_error_envelope(self):
        for method, path, body in (("GET", "/internal/health", None),
                                   ("POST", "/internal/model/prescriptions/build", self.body)):
            status, result = self.call(method, path, body, token=False)
            self.assertEqual(401, status)
            self.assertEqual("INVALID_SERVICE_TOKEN", result["error"]["code"])
            self.assertTrue(result["trace_id"])

    def test_invalid_json_and_business_error(self):
        for body in (b'{"a":1,"a":2}', b'{"value":NaN}', b'[]'):
            self.assertEqual(400, self.call("POST", "/internal/model/prescriptions/build", body)[0])
        request = request_fixture()
        request["runner_state"] = None
        self.assertEqual(422, self.call("POST", "/internal/model/prescriptions/build", canonical(request))[0])

    def test_missing_token_configuration_and_busy_service(self):
        with patch.object(self.server, "service_token", None):
            self.assertEqual(503, self.call("GET", "/internal/health")[0])
        for _ in range(4):
            self.server.calculation_slots.acquire()
        try:
            self.assertEqual(503, self.call("POST", "/internal/model/prescriptions/build", self.body)[0])
        finally:
            for _ in range(4):
                self.server.calculation_slots.release()
        self.server.service_analysis_slots.acquire()
        try:
            status, result = self.call("POST", SERVICE_ENDPOINT, self.service_body)
            self.assertEqual(503, status)
            self.assertEqual("MODEL_BUSY", result["error"]["code"])
        finally:
            self.server.service_analysis_slots.release()

    def test_disconnected_client_does_not_escape_reply(self):
        handler = object.__new__(Handler)
        handler.send_response = Mock()
        handler.send_header = Mock()
        handler.end_headers = Mock()
        handler.wfile = Mock()
        handler.wfile.write.side_effect = BrokenPipeError()
        handler.reply(200, b"{}")

    def test_remote_binding_cannot_disable_authentication(self):
        with self.assertRaises(ValueError):
            create_server("0.0.0.0", 0)
        with self.assertRaises(ValueError):
            create_server(port=0, service_token="short")
        for slots in (0, 5, True):
            with self.subTest(slots=slots), self.assertRaises(ValueError):
                create_server(port=0, service_token=self.token, service_analysis_slots=slots)
        with patch.object(self.server, "authenticate_all", True):
            self.assertEqual(401, self.call("GET", "/internal/v3/model-info", token=False)[0])


if __name__ == "__main__":
    unittest.main()
