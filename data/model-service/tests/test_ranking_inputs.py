from dataclasses import replace
from datetime import datetime
import unittest

from paceon_model_service.ranking_inputs import ranking_input
from running_model.schemas import Device, Pause, RunKind, RunRecord, Sample


def run_fixture():
    return RunRecord(run_id="run-1", user_id="7", kind=RunKind.DAILY,
                     started_at=datetime(2026, 9, 20, 23, 50), tz_offset_min=540,
                     duration_s=900, elapsed_s=930, distance_m=2500,
                     samples=tuple(Sample(t, d) for t, d in
                                   ((0, 100), (400, 1100), (430, 1100), (830, 2100), (930, 2600))),
                     pauses=(Pause(400, 430, "user"),))


class RankingInputTest(unittest.TestCase):
    def test_full_kilometers_exclude_pause_and_fast_partial_tail(self):
        result = ranking_input(run_fixture(), fingerprint="source-1")
        self.assertTrue(result["eligible"])
        self.assertEqual(2500, result["distance_m"])
        self.assertEqual(["FULL", "FULL"], [s["split_type"] for s in result["splits"]])
        self.assertEqual([1, 2], [s["split_index"] for s in result["splits"]])
        self.assertEqual([400, 400], [s["active_duration_s"] for s in result["splits"]])
        self.assertEqual(400, result["best_1km_pace_s"])
        self.assertEqual("2026-09-20T14:57:10Z", result["best_1km_ended_at"])
        self.assertEqual("2026-09-21T00:00:00+09:00", result["week_start"])
        self.assertEqual("2026-09-28T00:00:00+09:00", result["week_end"])
        self.assertEqual("source-1", result["source_fingerprint"])

    def test_boundary_interpolation_and_half_up_rounding(self):
        run = replace(run_fixture(), samples=(Sample(0, 0), Sample(801, 2000)),
                      pauses=(), duration_s=801, elapsed_s=801, distance_m=2000)
        result = ranking_input(run, fingerprint="source-2")
        self.assertEqual([401, 401], [s["pace_sec_per_km"] for s in result["splits"]])
        self.assertEqual(400.5, result["splits"][0]["active_duration_s"])
        self.assertEqual("2026-09-20T14:56:40.500000Z", result["best_1km_ended_at"])

    def test_tests_manual_distance_and_short_runs_are_not_ranked(self):
        base = run_fixture()
        for kind in (RunKind.TEST_EASY20, RunKind.TEST_6MIN, RunKind.TEST_12MIN, RunKind.RETEST_12MIN):
            result = ranking_input(replace(base, kind=kind), fingerprint="test")
            self.assertFalse(result["eligible"])
            self.assertIsNone(result["best_1km_pace_s"])
        result = ranking_input(replace(base, device=Device(distance_source="manual")), fingerprint="manual")
        self.assertIn("MANUAL_DISTANCE", result["exclusion_reasons"])
        result = ranking_input(replace(base, samples=(Sample(0, 0), Sample(400, 999.99)), pauses=()), fingerprint="short")
        self.assertEqual(999, result["distance_m"])
        self.assertIn("DISTANCE_BELOW_1000M", result["exclusion_reasons"])

    def test_distance_outlier_cannot_create_a_fast_kilometer(self):
        run = replace(run_fixture(), samples=(Sample(0, 0), Sample(1, 2000), Sample(501, 3000)),
                      pauses=(), duration_s=501, elapsed_s=501)
        result = ranking_input(run, fingerprint="outlier")
        self.assertFalse(result["eligible"])
        self.assertIn("GPS_QUALITY_LOW", result["exclusion_reasons"])
        self.assertEqual([], result["splits"])

    def test_reprocessing_replaces_source_and_does_not_accumulate(self):
        run = run_fixture()
        first = ranking_input(run, fingerprint="v1")
        self.assertEqual(first, ranking_input(run, fingerprint="v1"))
        second = ranking_input(run, fingerprint="v2")
        self.assertEqual(first["distance_m"], second["distance_m"])
        self.assertNotEqual(first["source_fingerprint"], second["source_fingerprint"])

    def test_pause_distance_does_not_create_a_faster_kilometer(self):
        run = replace(run_fixture(), samples=(Sample(0, 0), Sample(400, 1000),
                      Sample(500, 1500), Sample(900, 2500)), pauses=(Pause(400, 500, "user"),),
                      duration_s=800, elapsed_s=900)
        result = ranking_input(run, fingerprint="pause-distance")
        self.assertEqual(2500, result["distance_m"])
        self.assertEqual([400, 400], [s["pace_sec_per_km"] for s in result["splits"]])
        self.assertEqual("2026-09-20T14:58:20Z", result["best_1km_ended_at"])

    def test_distance_can_contribute_without_a_full_unpaused_pace_candidate(self):
        run = replace(run_fixture(), samples=(Sample(0, 0), Sample(200, 500),
                      Sample(300, 1000), Sample(400, 1250)), pauses=(Pause(200, 300, "user"),),
                      duration_s=300, elapsed_s=400)
        result = ranking_input(run, fingerprint="distance-only")
        self.assertTrue(result["eligible"])
        self.assertEqual(1250, result["distance_m"])
        self.assertEqual([], result["splits"])
        self.assertIsNone(result["best_1km_pace_s"])


if __name__ == "__main__":
    unittest.main()
