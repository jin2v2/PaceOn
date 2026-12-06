import copy
import contextlib
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from paceon_contracts.summary import canonical, decode
from paceon_model_service.service_analysis import analyze_service_input, analyze_service_request
from paceon_model_service.service_fixture import request_fixture


class ServiceAnalysisTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.fixture = request_fixture(daily=True)

    def test_initial_tests_then_daily_reaches_public_state_and_complete_reports(self):
        result = analyze_service_input(self.fixture)
        self.assertEqual("READY", result["state_status"])
        self.assertEqual(4, len(result["results"]))
        self.assertTrue(all(r["status"] == "COMPLETED" for r in result["results"]))
        self.assertEqual("7", result["full_state"]["user_id"])
        self.assertTrue(result["current"]["state_json"]["zones"])
        self.assertNotIn("hr_vo2_baseline", result["current"]["state_json"])
        self.assertEqual(4, result["results"][-1]["result_row"]["report_json"]["rpe"]["value"])

    def test_test_and_daily_reports_both_carry_a_five_second_chart_series(self):
        result = analyze_service_input(self.fixture)
        for r in result["results"]:
            report = r["result_row"]["report_json"]
            chart = report["chart_series"]
            self.assertEqual(5, chart[0]["t"])
            self.assertTrue(all(b["t"] - a["t"] == 5 for a, b in zip(chart, chart[1:])))
            self.assertLessEqual(abs(len(chart) - report["summary"]["duration_s"] / 5), 1)
            self.assertTrue(report["splits"])   # 1분 스플릿은 그대로 남는다

    def test_initial_tests_do_not_require_a_screening_input(self):
        request = copy.deepcopy(self.fixture)
        request["runs"] = request["runs"][:1]
        result = analyze_service_input(request)
        self.assertEqual("WAITING_INITIAL_TESTS", result["state_status"])
        self.assertIsNone(result["current"])
        self.assertEqual("COMPLETED", result["results"][0]["status"])
        self.assertGreater(result["results"][0]["result_row"]["distance_m"], 2800)
        self.assertEqual("TEST_6MIN", result["test_status"]["next_run_type"])
        self.assertEqual("READY", analyze_service_input(self.fixture)["test_status"]["initialization_status"])

    def test_missing_prescription_keeps_daily_pending(self):
        request = copy.deepcopy(self.fixture)
        request["runs"][-1]["prescription"] = None
        result = analyze_service_input(request)
        self.assertEqual("WAITING_PRESCRIPTION", result["results"][-1]["reason"])
        self.assertIsNone(result["results"][-1]["result_row"])

    def test_optional_rpe_does_not_block_reports_and_missing_offset_defaults_to_zero(self):
        request = copy.deepcopy(self.fixture)
        request["runs"][1]["rpe_cr10"] = None
        result = analyze_service_input(request)
        self.assertEqual("COMPLETED", result["results"][1]["status"])
        self.assertEqual("READY", result["state_status"])
        request["runs"][1]["effort_start_s"] = None
        implicit = analyze_service_input(request)
        request["runs"][1]["effort_start_s"] = 0
        explicit = analyze_service_input(request)
        self.assertEqual(explicit["results"][1]["status"], implicit["results"][1]["status"])
        self.assertEqual(explicit["results"][1]["result_row"]["distance_m"],
                         implicit["results"][1]["result_row"]["distance_m"])

    def test_walking_r1_stays_in_progress_until_all_three_tests_arrive(self):
        from datetime import datetime
        from running_model.fixtures import make_run
        from running_model.schemas import RunKind
        from paceon_model_service.service_fixture import entry
        request = copy.deepcopy(self.fixture)
        run = make_run("walking", RunKind.TEST_EASY20, datetime(2026, 9, 1, 7),
                       [(600, 2.4, 140), (300, 1.2, 120), (300, 2.4, 140)], rpe=4, user_id="7")
        tests = [entry(run, 101), *request["runs"][1:3]]
        for count, next_kind in ((1, "TEST_6MIN"), (2, "TEST_12MIN"), (3, None)):
            with self.subTest(count=count):
                request["runs"] = tests[:count]
                result = analyze_service_input(request)
                self.assertEqual(next_kind, result["test_status"]["next_run_type"])
                if count < 3:
                    self.assertEqual("IN_PROGRESS", result["test_status"]["initialization_status"])
                    self.assertEqual("WAITING_INITIAL_TESTS", result["state_status"])
                    self.assertIsNone(result["current"])
                    self.assertIsNone(result["full_state"])
                    self.assertIsNone(result["test_status"]["retest_due_at"])
                else:
                    self.assertEqual("READY", result["test_status"]["initialization_status"])
                    self.assertEqual("READY", result["current"]["state_json"]["initialization_status"])
                    self.assertEqual("beginner", result["full_state"]["tier"])
                    self.assertAlmostEqual(40.1, result["full_state"]["vdot"], delta=0.05)

    def test_public_zones_and_ranking_inputs_match_api_contract(self):
        result = analyze_service_input(self.fixture)
        for zone in result["current"]["state_json"]["zones"]:
            self.assertEqual(zone["pace_sec_km"], zone["pace_sec_per_km"])
        self.assertFalse(result["results"][0]["result_row"]["report_json"]["ranking"]["eligible"])
        self.assertTrue(result["results"][-1]["result_row"]["report_json"]["ranking"]["eligible"])
        report = result["results"][-1]["result_row"]["report_json"]
        self.assertEqual(report["best_km_split"]["ended_at"], report["ranking"]["best_1km_ended_at"])
        self.assertEqual(report["best_km_split"]["split_index"],
                         min(report["ranking"]["splits"], key=lambda s: s["pace_sec_per_km"])["split_index"])

    def test_retest_cannot_replace_missing_initial_effort_tests(self):
        from dataclasses import replace
        from datetime import datetime, timedelta
        from running_model.fixtures import make_run, runner_a_tests
        from running_model.schemas import RunKind
        from paceon_model_service.service_fixture import entry
        request = copy.deepcopy(self.fixture)
        walking = make_run("walking", RunKind.TEST_EASY20, datetime(2026, 9, 1, 7),
                           [(600, 2.4, 140), (300, 1.2, 120), (300, 2.4, 140)], rpe=4, user_id="7")
        retest = replace(runner_a_tests()[2], user_id="7", kind=RunKind.RETEST_12MIN,
                         started_at=walking.started_at + timedelta(days=28))
        request["runs"] = [entry(walking, 101), entry(retest, 105)]
        result = analyze_service_input(request)
        self.assertEqual("WAITING_INITIAL_TESTS", result["state_status"])
        self.assertEqual("IN_PROGRESS", result["test_status"]["initialization_status"])
        self.assertEqual("TEST_6MIN", result["test_status"]["next_run_type"])
        self.assertIsNone(result["test_status"]["tests"]["r2"]["run_id"])
        self.assertIsNone(result["test_status"]["tests"]["r3"]["run_id"])
        self.assertEqual(["COMPLETED", "WAITING"], [r["status"] for r in result["results"]])
        self.assertIsNone(result["current"])
        self.assertIsNone(result["full_state"])

    def test_each_missing_initial_test_prevents_public_state(self):
        for missing, next_kind in enumerate(("TEST_EASY20", "TEST_6MIN", "TEST_12MIN")):
            with self.subTest(missing=next_kind):
                request = copy.deepcopy(self.fixture)
                request["runs"] = [run for i, run in enumerate(request["runs"][:3]) if i != missing]
                result = analyze_service_input(request)
                self.assertIsNone(result["current"])
                self.assertIsNone(result["full_state"])
                self.assertEqual("IN_PROGRESS", result["test_status"]["initialization_status"])
                self.assertEqual(next_kind, result["test_status"]["next_run_type"])

    def test_incomplete_r1_is_invalid_and_later_retry_can_initialize(self):
        from dataclasses import replace
        from datetime import datetime, timedelta
        from running_model.fixtures import make_run, runner_a_tests
        from running_model.schemas import RunKind
        from paceon_model_service.service_fixture import entry
        request = copy.deepcopy(self.fixture)
        short = make_run("short-r1", RunKind.TEST_EASY20, datetime(2026, 9, 1, 7),
                         [(600, 2.4, 140)], rpe=4, user_id="7")
        request["runs"] = [entry(short, 101), *request["runs"][1:3]]
        result = analyze_service_input(request)
        self.assertIsNone(result["current"])
        self.assertEqual("INVALID", result["test_status"]["tests"]["r1"]["status"])
        self.assertEqual("TEST_EASY20", result["test_status"]["next_run_type"])
        self.assertEqual({request["runs"][0]["run_id"]: "TEST_EASY20_INCOMPLETE"},
                         result["test_status"]["invalid_test_reasons"])
        r1 = runner_a_tests()[0]
        request["runs"].append(entry(replace(r1, user_id="7", started_at=r1.started_at + timedelta(days=1)), 106))
        result = analyze_service_input(request)
        self.assertEqual("READY", result["test_status"]["initialization_status"])
        self.assertIsNotNone(result["full_state"])

    def test_later_failed_attempt_keeps_an_earlier_valid_initial_test_selected(self):
        from datetime import datetime
        from running_model.fixtures import make_run
        from running_model.schemas import RunKind
        from paceon_model_service.service_fixture import entry

        request = copy.deepcopy(self.fixture)
        request["runs"] = request["runs"][:2]
        selected_r1 = request["runs"][0]["run_id"]
        short = make_run("later-short-r1", RunKind.TEST_EASY20, datetime(2026, 9, 5, 7),
                         [(600, 2.4, 140)], rpe=4, user_id="7")
        failed = entry(short, 105)
        request["runs"].append(failed)

        pending = analyze_service_input(request)
        self.assertEqual("INVALID", next(row for row in pending["results"]
                                         if row["run_id"] == failed["run_id"])["status"])
        self.assertEqual({"status": "COMPLETED", "run_id": selected_r1},
                         pending["test_status"]["tests"]["r1"])
        self.assertEqual("TEST_12MIN", pending["test_status"]["next_run_type"])

        request["runs"].append(copy.deepcopy(self.fixture["runs"][2]))
        ready = analyze_service_input(request)
        self.assertEqual("READY", ready["test_status"]["initialization_status"])
        self.assertEqual(selected_r1, ready["test_status"]["tests"]["r1"]["run_id"])

    def test_newer_valid_initial_attempt_replaces_selected_failed_retry(self):
        from dataclasses import replace
        from datetime import datetime
        from running_model.fixtures import make_run, runner_a_tests
        from running_model.schemas import RunKind
        from paceon_model_service.service_fixture import entry

        request = copy.deepcopy(self.fixture)
        request["runs"] = request["runs"][:2]
        short = make_run("later-short-r1", RunKind.TEST_EASY20, datetime(2026, 9, 5, 7),
                         [(600, 2.4, 140)], rpe=4, user_id="7")
        request["runs"].append(entry(short, 105))
        valid = replace(runner_a_tests()[0], user_id="7", run_id="new-valid-r1",
                        started_at=datetime(2026, 9, 6, 7))
        new_attempt = entry(valid, 106)
        request["runs"].append(new_attempt)

        pending = analyze_service_input(request)
        self.assertEqual({"status": "COMPLETED", "run_id": new_attempt["run_id"]},
                         pending["test_status"]["tests"]["r1"])
        self.assertEqual("TEST_12MIN", pending["test_status"]["next_run_type"])

        request["runs"].append(copy.deepcopy(self.fixture["runs"][2]))
        ready = analyze_service_input(request)
        self.assertEqual("READY", ready["test_status"]["initialization_status"])
        self.assertEqual(new_attempt["run_id"], ready["test_status"]["tests"]["r1"]["run_id"])

    def test_stop_tolerance_reaches_invalid_reasons(self):
        from datetime import datetime
        from running_model.fixtures import make_run
        from running_model.schemas import RunKind
        from paceon_model_service.service_fixture import entry

        at = datetime(2026, 9, 10, 7)

        def r3(run_id, at, stop_s):
            speed = 2600 / (720 - stop_s)
            return make_run(run_id, RunKind.TEST_12MIN, at,
                            [(600, 2.2, 140), (300, speed, 180), (stop_s, 0.0, 180), (420 - stop_s, speed, 180),
                             (300, 2.0, 150)], rpe=9, effort_start_s=600, user_id="7")

        def r1(run_id, at, stop_s):
            speed = 2900 / (1200 - stop_s)
            return make_run(run_id, RunKind.TEST_EASY20, at,
                            [(600, speed, 148), (stop_s, 0.0, 148), (600 - stop_s, speed, 148)], rpe=3, user_id="7")

        cases = (
            ("r3 20s", r3, 20, "COMPLETED", None),
            ("r3 31s", r3, 31, "INVALID", "TEST_EFFORT_PAUSED"),
            ("r1 25s", r1, 25, "COMPLETED", None),
            ("r1 31s", r1, 31, "INVALID", "TEST_EASY20_PAUSED"),
        )
        for name, build, stop_s, status, reason in cases:
            with self.subTest(name):
                request = copy.deepcopy(self.fixture)
                attempt = entry(build(name, at, stop_s), 201)
                # R3 needs valid R1·R2 before it; R1 is judged on its own.
                request["runs"] = (request["runs"][:2] if build is r3 else []) + [attempt]
                result = analyze_service_input(request)
                row = next(r for r in result["results"] if r["run_id"] == attempt["run_id"])
                self.assertEqual(status, row["status"])
                self.assertEqual({} if reason is None else {attempt["run_id"]: reason},
                                 result["test_status"]["invalid_test_reasons"])

    def test_late_historical_rpe_replay_is_repeatable_and_changes_later_provenance(self):
        request = copy.deepcopy(self.fixture)
        first = analyze_service_request(canonical(request))
        self.assertEqual(first, analyze_service_request(canonical(request)))
        request["runs"][0]["rpe_cr10"] = 5
        later = decode(analyze_service_request(canonical(request)))
        self.assertNotEqual(decode(first)["full_state"]["load"], later["full_state"]["load"])
        self.assertEqual(later, decode(analyze_service_request(canonical(request))))

    def test_foreign_prescription_and_missing_chunk_are_rejected(self):
        request = copy.deepcopy(self.fixture)
        request["runs"][-1]["prescription"]["user_id"] = "8"
        with self.assertRaises(ValueError): analyze_service_input(request)
        request = copy.deepcopy(self.fixture)
        request["runs"][0]["batches"].pop()
        with self.assertRaises(ValueError): analyze_service_input(request)

    def test_retest_uses_retest_path_and_does_not_apply_daily_delta_twice(self):
        request = copy.deepcopy(self.fixture)
        # Use another complete synthetic request's 12-min data with a later timestamp and ID.
        from dataclasses import replace
        from datetime import timedelta
        from running_model.fixtures import runner_a_tests
        from running_model.schemas import RunKind
        from paceon_model_service.service_fixture import entry
        run = runner_a_tests()[2]
        request["runs"].append(entry(replace(run, kind=RunKind.RETEST_12MIN,
            started_at=run.started_at + timedelta(days=28), user_id="7"), 105))
        result = analyze_service_input(request)
        self.assertEqual("READY", result["state_status"])
        self.assertEqual("RETESTED", result["results"][-1]["result_row"]["report_json"]["test_status"])

    def test_invalid_test_is_distinct_from_processing_and_can_be_retried(self):
        request = copy.deepcopy(self.fixture)
        request["runs"] = request["runs"][:2]
        request["runs"][1]["effort_start_s"] = 2000
        result = analyze_service_input(request)
        self.assertEqual("INVALID", result["test_status"]["tests"]["r2"]["status"])
        self.assertEqual("TEST_6MIN", result["test_status"]["next_run_type"])
        self.assertEqual("INVALID_TEST_REQUIRES_RETRY", result["test_status"]["analysis_reasons"]["r2"])
        self.assertEqual({request["runs"][1]["run_id"]: "TEST_EFFORT_INCOMPLETE"},
                         result["test_status"]["invalid_test_reasons"])
        request["runs"][1]["effort_start_s"] = self.fixture["runs"][1]["effort_start_s"]
        self.assertEqual({}, analyze_service_input(request)["test_status"]["invalid_test_reasons"])

    def test_paused_effort_exposes_reason_without_exception_message(self):
        request = copy.deepcopy(self.fixture)
        request["runs"] = request["runs"][:2]
        for batch in request["runs"][1]["batches"]:
            for sample in batch["samples"]:
                if 650 <= sample["seq"] < 690:  # 40s, beyond the 30s stop tolerance
                    sample["state"] = "USER_PAUSED"
        result = analyze_service_input(request)
        self.assertEqual("INVALID", result["test_status"]["tests"]["r2"]["status"])
        self.assertEqual({request["runs"][1]["run_id"]: "TEST_EFFORT_PAUSED"},
                         result["test_status"]["invalid_test_reasons"])

    def test_invalid_retest_reason_is_available_even_without_an_initial_step(self):
        from dataclasses import replace
        from datetime import timedelta
        from running_model.fixtures import runner_a_tests
        from running_model.schemas import RunKind
        from paceon_model_service.service_fixture import entry
        request = copy.deepcopy(self.fixture)
        run = runner_a_tests()[2]
        retest = entry(replace(run, kind=RunKind.RETEST_12MIN, user_id="7",
                               started_at=run.started_at + timedelta(days=28)), 105)
        retest["effort_start_s"] = 2000
        request["runs"].append(retest)
        result = analyze_service_input(request)
        self.assertEqual("READY", result["test_status"]["initialization_status"])
        self.assertEqual({retest["run_id"]: "TEST_EFFORT_INCOMPLETE"},
                         result["test_status"]["invalid_test_reasons"])

    def test_invalid_test_attempt_does_not_block_a_later_valid_retry(self):
        from dataclasses import replace
        from datetime import timedelta
        from running_model.fixtures import runner_a_tests
        from paceon_model_service.service_fixture import entry
        request = copy.deepcopy(self.fixture)
        request["runs"][1]["effort_start_s"] = 2000
        run = runner_a_tests()[1]
        request["runs"].append(entry(replace(run, started_at=run.started_at + timedelta(days=1), user_id="7"), 106))
        result = analyze_service_input(request)
        self.assertEqual("INVALID", next(r for r in result["results"] if r["run_session_id"] == 102)["status"])
        self.assertEqual("READY", result["state_status"])

    def test_missing_heart_rate_is_not_invented_in_test_observations(self):
        request = copy.deepcopy(self.fixture)
        request["runs"] = request["runs"][:1]
        for batch in request["runs"][0]["batches"]:
            for sample in batch["samples"]:
                sample["heartRate"] = None
        result = analyze_service_input(request)
        row = result["results"][0]["result_row"]
        self.assertIsNone(row["avg_hr_bpm"])
        self.assertIn("hr_quality_none", row["report_json"]["data_notes"])


class PrescriptionCliTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.state = analyze_service_input(request_fixture(daily=True))["full_state"]

    def invoke(self, user_id):
        from paceon_model_service.build_prescription import main
        with tempfile.TemporaryDirectory() as temporary:
            state_file = Path(temporary) / "state.json"
            state_file.write_bytes(canonical(self.state))
            argv = ["build_prescription", "--state", str(state_file), "--user-id", str(user_id),
                    "--id", "501", "--zone", "Z2", "--minutes", "25",
                    "--created-at", "2026-09-20T10:00:00+09:00"]
            output = io.StringIO()
            with patch("sys.argv", argv), contextlib.redirect_stdout(output):
                main()
            return decode(output.getvalue().encode())

    def test_explicit_target_user_is_preserved_in_generated_prescription(self):
        result = self.invoke(7)
        self.assertEqual("7", result["user_id"])
        self.assertEqual("501", result["prescription_id"])

    def test_foreign_state_is_rejected_before_plan_generation(self):
        with patch("paceon_model_service.build_prescription.build_session") as build:
            with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
                self.invoke(8)
            self.assertEqual(2, error.exception.code)
            build.assert_not_called()


if __name__ == "__main__": unittest.main()
