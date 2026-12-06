"""§10 테스트 벡터(러너 A/B/C) 고정. 허용 오차(§0-5): VDOT ±0.05, 페이스 ±1초/km, 거리 ±0.02km, 심박 ±1bpm.

스펙 §6.5 표와 의도적으로 다른 값(session_builder 모듈 docstring 참고):
- (40,Z5) time_unfilled: 스펙 2min → 캡 후 실제 남는 시간 7min
- (60,Z5) time_unfilled: 스펙 19min → 27min. 스펙 표의 "실제 시간 41"은 참조 구현으로도 33.5분.
"""

from __future__ import annotations

import unittest
from datetime import date, datetime

from running_model.config import DEFAULT_CONFIG as cfg
from running_model.core.formulas import (
    bmi,
    cooper_vo2max,
    critical_speed,
    hrmax_tanaka,
    pct_vo2max_sustainable,
    race_time_min,
    riegel_time_min,
    swain_pct_vo2max,
    vdot_from_effort,
    vo2_at_speed,
)
from running_model.core.zones import hr_target_for_pct, zone_table
from running_model.fixtures import (
    RUNNER_A_PROFILE,
    make_run,
    runner_a_state,
    runner_a_tests,
    runner_b_state,
    runner_c_state,
)
from running_model.formatting import fmt_pace, fmt_time
from running_model.post_run import process_run
from running_model.schemas import Confidence, RunKind, Tier, Zone
from running_model.session_builder import build_session
from running_model.test_model import init_state_from_tests

TOL_VDOT, TOL_PACE, TOL_DIST, TOL_HR = 0.05, 1.0, 0.02, 1


def sec(pace: str) -> float:
    m, s = pace.split(":")
    return int(m) * 60 + int(s)


class FormulaVectors(unittest.TestCase):
    def test_pct_vo2max(self) -> None:
        self.assertAlmostEqual(pct_vo2max_sustainable(6), 1.0692, places=4)
        self.assertAlmostEqual(pct_vo2max_sustainable(12), 0.9919, places=4)

    def test_vdot_from_two_efforts(self) -> None:
        v6, v12 = vdot_from_effort(1380, 6), vdot_from_effort(2600, 12)
        self.assertAlmostEqual(v6, 40.05, delta=TOL_VDOT)
        self.assertAlmostEqual(v12, 40.10, delta=TOL_VDOT)
        self.assertAlmostEqual((v6 + v12) / 2, 40.1, delta=TOL_VDOT)

    def test_critical_speed(self) -> None:
        cs, dp = critical_speed(1380, 360, 2600, 720)
        self.assertAlmostEqual(cs, 3.389, delta=0.001)
        self.assertEqual(fmt_pace(1000 / cs), "4:55")
        self.assertAlmostEqual(dp, 160, delta=1)

    def test_cooper_tanaka_bmi(self) -> None:
        self.assertAlmostEqual(cooper_vo2max(2600), 46.8, delta=0.05)
        self.assertAlmostEqual(hrmax_tanaka(34), 184.2, places=6)
        self.assertAlmostEqual(bmi(72, 175), 23.5, delta=0.05)

    def test_swain_derived_implied_vdot_is_population_biased(self) -> None:
        pct_hr = 148 / 188
        self.assertAlmostEqual(pct_hr, 0.787, places=3)
        pct = swain_pct_vo2max(pct_hr)
        assert pct is not None
        implied = vo2_at_speed(2900 / 20) / pct
        self.assertAlmostEqual(implied, 37.4, delta=TOL_VDOT)
        self.assertIsNone(swain_pct_vo2max(0.95))  # 유효범위 밖 외삽 금지

    def test_equivalent_race_times(self) -> None:
        expected = {1000: ("4:12", "4:21"), 3000: ("14:00", "13:58"), 5000: ("24:03", "24:00"),
                    10000: ("49:54", "50:02"), 21097.5: ("1:50:40", "1:50:24"), 42195: ("3:49:09", "3:50:11")}
        for d, (daniels, riegel) in expected.items():
            self.assertEqual(fmt_time(race_time_min(40.1, d)), daniels, msg=f"Daniels {d}")
            self.assertEqual(fmt_time(riegel_time_min(12, 2600, d)), riegel, msg=f"Riegel {d}")


class ZoneVectors(unittest.TestCase):
    def test_zone_table_runner_a(self) -> None:
        table = zone_table(40.1, 188)
        expected = {
            Zone.Z1: (("6:59", "6:23"), (122, 135)),
            Zone.Z2: (("6:23", "5:50"), (135, 149)),
            Zone.Z3: (("5:47", "5:17"), (150, 167)),
            Zone.Z4: (("5:20", "5:05"), (165, 173)),
            Zone.Z5: (("4:47", "4:35"), (182, 188)),
        }
        for z, ((slow, fast), (lo, hi)) in expected.items():
            self.assertAlmostEqual(table[z]["pace_sec_km"][0], sec(slow), delta=TOL_PACE, msg=z)
            self.assertAlmostEqual(table[z]["pace_sec_km"][1], sec(fast), delta=TOL_PACE, msg=z)
            self.assertAlmostEqual(table[z]["hr_bpm"][0], lo, delta=TOL_HR, msg=z)
            self.assertAlmostEqual(table[z]["hr_bpm"][1], hi, delta=TOL_HR, msg=z)

    def test_segment_hr_targets(self) -> None:
        for pct, hr in ((0.62, 127), (0.66, 134), (0.70, 142), (0.80, 160), (0.88, 173), (1.00, 188)):
            self.assertAlmostEqual(hr_target_for_pct(pct, 188), hr, delta=TOL_HR, msg=pct)
        self.assertEqual(hr_target_for_pct(0.50, 188), round(0.65 * 188))  # 하단 클램프
        self.assertIsNone(hr_target_for_pct(0.80, None))


class SessionBuilderVectors(unittest.TestCase):
    # (T, zone, dist_km, total_min, avg_pace, main_label, main_pace, main_hr, n_main, flags)
    RUNNER_A_ROWS = [
        (20, "Z2", 3.28, 20.0, "6:06", "E", "6:06", 142, 1, []),
        (20, "Z3", 3.31, 20.0, "6:02", "M", "5:29", 160, 1, []),
        (20, "Z4", 3.28, 20.0, "6:06", "E", "6:06", 142, 1, ["insufficient_time_for_quality→built_as_Z2"]),
        (30, "Z2", 4.92, 30.0, "6:06", "E", "6:06", 142, 1, []),
        (30, "Z3", 5.14, 30.0, "5:50", "M", "5:29", 160, 1, []),
        (30, "Z4", 5.19, 30.0, "5:47", "T", "5:05", 173, 1, []),
        (30, "Z5", 5.04, 30.0, "5:57", "I", "4:35", 188, 3, []),
        (40, "Z5", 5.50, 33.5, "6:05", "I", "4:35", 188, 2,
         ["I_volume_capped:3->2", "session_distance_capped:6.2->5.5km", "time_unfilled:7min"]),
        (45, "Z2", 5.50, 33.6, "6:06", "E", "6:06", 142, 1,
         ["session_distance_capped:7.4->5.5km", "time_unfilled:11min"]),
        (45, "Z4", 5.50, 31.1, "5:39", "T", "5:05", 173, 1,
         ["session_distance_capped:7.7->5.5km", "time_unfilled:14min"]),
        (60, "Z2", 5.50, 33.6, "6:06", "E", "6:06", 142, 1,
         ["session_distance_capped:9.4->5.5km", "time_unfilled:26min"]),
        (60, "Z4", 5.50, 31.4, "5:43", "T", "5:05", 173, 2,
         ["session_distance_capped:10.3->5.5km", "reps_reduced", "time_unfilled:29min"]),
        (60, "Z5", 5.50, 33.5, "6:05", "I", "4:35", 188, 2,
         ["I_volume_capped:5->2", "session_distance_capped:6.6->5.5km", "time_unfilled:27min"]),
    ]

    def _check_row(self, state, row) -> None:
        T, z, dist, total, avg, label, pace, hr, n_main, flags = row
        p = build_session(T, z, state, cfg)
        with self.subTest(T=T, zone=z):
            self.assertAlmostEqual(p.dist_km, dist, delta=TOL_DIST)
            self.assertAlmostEqual(p.total_min, total, delta=0.1)
            self.assertAlmostEqual(p.avg_pace_sec_km, sec(avg), delta=TOL_PACE)
            mains = p.main_segments
            self.assertEqual(len(mains), n_main)
            self.assertEqual(mains[0].label, label)
            self.assertAlmostEqual(mains[0].pace_sec_km, sec(pace), delta=TOL_PACE)
            self.assertAlmostEqual(mains[0].hr_bpm, hr, delta=TOL_HR)
            self.assertEqual(list(p.flags), flags)
            self.assertEqual(p.capped, any(f.startswith("session_distance_capped") for f in flags))

    def test_runner_a_table(self) -> None:
        state = runner_a_state()
        for row in self.RUNNER_A_ROWS:
            self._check_row(state, row)

    def test_runner_a_30_z4_segments(self) -> None:
        p = build_session(30, "Z4", runner_a_state(), cfg)
        got = [(s.label, round(s.minutes, 1), fmt_pace(s.pace_sec_km), s.pct_vdot, s.hr_bpm) for s in p.segments]
        self.assertEqual(got, [("WU", 8.0, "6:43", 0.62, 127), ("T", 15.0, "5:05", 0.88, 173), ("CD", 7.0, "6:43", 0.62, 127)])
        self.assertEqual(p.zone, Zone.Z4)
        self.assertEqual(p.requested_zone, Zone.Z4)
        self.assertEqual(p.confidence, Confidence.HIGH)
        self.assertEqual(p.state_snapshot["vdot"], 40.1)

    def test_runner_a_30_z5_reps(self) -> None:
        p = build_session(30, "Z5", runner_a_state(), cfg)
        labels = [s.label for s in p.segments]
        self.assertEqual(labels, ["WU", "I", "jog", "I", "jog", "I", "CD"])
        self.assertTrue(all(abs(s.minutes - 3.0) < 1e-9 for s in p.segments if s.label == "I"))
        self.assertTrue(all(abs(s.minutes - 2.0) < 1e-9 for s in p.segments if s.label == "jog"))

    def test_runner_a_60_z4_cruise_reduced(self) -> None:
        p = build_session(60, "Z4", runner_a_state(), cfg)
        labels = [s.label for s in p.segments]
        self.assertEqual(labels, ["WU", "T", "jog", "T", "CD"])
        for s in p.segments:
            if s.label == "T":
                self.assertAlmostEqual(s.minutes, 8.7, delta=0.1)
            if s.label == "jog":
                self.assertAlmostEqual(s.minutes, 1.0, delta=1e-9)

    def test_beginner_b(self) -> None:
        state = runner_b_state()
        p = build_session(25, "Z2", state, cfg)
        self.assertAlmostEqual(p.dist_km, 3.30, delta=TOL_DIST)
        self.assertAlmostEqual(p.total_min, 24.0, delta=0.1)
        self.assertAlmostEqual(p.main_segments[0].pace_sec_km, sec("7:17"), delta=TOL_PACE)
        self.assertAlmostEqual(p.main_segments[0].hr_bpm, 134, delta=TOL_HR)

        p = build_session(30, "Z3", state, cfg)
        self.assertAlmostEqual(p.dist_km, 3.30, delta=TOL_DIST)
        self.assertAlmostEqual(p.total_min, 23.4, delta=0.1)
        wu, m, cd = p.segments
        self.assertAlmostEqual(wu.minutes, 5.0, delta=1e-9)
        self.assertAlmostEqual(m.minutes, 13.4, delta=0.1)
        self.assertAlmostEqual(m.pace_sec_km, sec("6:34"), delta=TOL_PACE)
        self.assertAlmostEqual(m.hr_bpm, 151, delta=TOL_HR)
        self.assertAlmostEqual(cd.minutes, 5.0, delta=1e-9)

        p = build_session(30, "Z4", state, cfg)
        self.assertAlmostEqual(p.dist_km, 3.30, delta=TOL_DIST)
        self.assertAlmostEqual(p.total_min, 23.2, delta=0.1)
        wu, t, cd = p.segments
        self.assertAlmostEqual(wu.minutes, 8.0, delta=1e-9)
        self.assertAlmostEqual(t.minutes, 10.2, delta=0.1)
        self.assertAlmostEqual(t.pace_sec_km, sec("6:05"), delta=TOL_PACE)
        self.assertAlmostEqual(t.hr_bpm, 164, delta=TOL_HR)

    def test_advanced_c(self) -> None:
        state = runner_c_state()
        p = build_session(60, "Z2", state, cfg)
        self.assertAlmostEqual(p.dist_km, 11.19, delta=TOL_DIST)
        self.assertAlmostEqual(p.total_min, 60.0, delta=0.1)
        self.assertAlmostEqual(p.main_segments[0].pace_sec_km, sec("5:22"), delta=TOL_PACE)
        self.assertAlmostEqual(p.main_segments[0].hr_bpm, 132, delta=TOL_HR)
        self.assertEqual(p.flags, ())

        p = build_session(50, "Z4", state, cfg)
        self.assertAlmostEqual(p.dist_km, 10.45, delta=TOL_DIST)
        self.assertEqual([s.label for s in p.segments], ["WU", "T", "jog", "T", "jog", "T", "CD"])
        self.assertAlmostEqual(p.segments[0].minutes, 12.0, delta=1e-9)
        self.assertAlmostEqual(p.segments[1].minutes, 9.3, delta=0.05)
        self.assertAlmostEqual(p.segments[1].pace_sec_km, sec("4:15"), delta=TOL_PACE)
        self.assertAlmostEqual(p.segments[1].hr_bpm, 170, delta=TOL_HR)
        self.assertAlmostEqual(p.segments[-1].minutes, 8.0, delta=1e-9)

        p = build_session(60, "Z5", state, cfg)
        self.assertAlmostEqual(p.dist_km, 9.42, delta=TOL_DIST)
        self.assertAlmostEqual(p.total_min, 48.0, delta=0.1)
        self.assertEqual(list(p.flags), ["I_volume_capped:5->3", "time_unfilled:12min"])
        self.assertEqual(len(p.main_segments), 3)
        self.assertAlmostEqual(p.main_segments[0].pace_sec_km, sec("3:50"), delta=TOL_PACE)
        self.assertAlmostEqual(p.main_segments[0].hr_bpm, 185, delta=TOL_HR)
        self.assertAlmostEqual(p.segments[-1].minutes, 15.0, delta=1e-9)

        p = build_session(90, "Z3", state, cfg)
        self.assertAlmostEqual(p.dist_km, 16.5, delta=TOL_DIST)
        self.assertAlmostEqual(p.total_min, 78.2, delta=0.1)
        self.assertEqual(list(p.flags), ["session_distance_capped:19.1->16.5km", "time_unfilled:12min"])
        wu, m, cd = p.segments
        self.assertAlmostEqual(m.minutes, 65.2, delta=0.1)
        self.assertAlmostEqual(m.pace_sec_km, sec("4:36"), delta=TOL_PACE)
        self.assertAlmostEqual(m.hr_bpm, 157, delta=TOL_HR)


class ModuleAVectors(unittest.TestCase):
    def test_runner_a_initial_state(self) -> None:
        runs = runner_a_tests()
        state = init_state_from_tests(RUNNER_A_PROFILE, runs, cfg)
        self.assertAlmostEqual(state.vdot, 40.1, delta=TOL_VDOT)
        self.assertAlmostEqual(state.vdot_calib, state.vdot)
        self.assertEqual(state.hrmax_obs, 188)
        self.assertEqual(state.hrmax, 188)
        self.assertAlmostEqual(state.hrmax_pred, 184.2, places=6)
        self.assertAlmostEqual(state.cs_mps, 3.389, delta=0.001)
        self.assertAlmostEqual(state.d_prime_m, 160, delta=1)
        self.assertAlmostEqual(state.cooper_vo2max, 46.8, delta=0.05)
        self.assertAlmostEqual(state.bmi, 23.5, delta=0.05)
        b = state.hr_vo2_baseline
        assert b is not None
        self.assertAlmostEqual(b.a, -34.29, delta=0.01)
        self.assertAlmostEqual(b.b, 0.3939, delta=0.0005)
        self.assertAlmostEqual(b.vo2(188) / pct_vo2max_sustainable(12), 40.10, delta=TOL_VDOT)
        self.assertEqual(state.tier, Tier.INTERMEDIATE)
        self.assertEqual(state.confidence, Confidence.HIGH)
        self.assertEqual(state.flags, ())
        self.assertEqual(state.vdot_band, (state.vdot - 1.5, state.vdot + 1.5))
        self.assertAlmostEqual(state.comfortable_km, 2.9, delta=TOL_DIST)
        self.assertAlmostEqual(state.longest_30d_km, max(r.distance_m for r in runs) / 1000, delta=TOL_DIST)
        self.assertEqual(state.last_test_at, date(2026, 9, 7))
        self.assertEqual(state.next_test_due_at, date(2026, 10, 5))
        self.assertEqual(len(state.rationale), 3)


class PostRunVectors(unittest.TestCase):
    def setUp(self) -> None:
        self.state = runner_a_state().replace(last_run_at=date(2026, 10, 3))

    def test_passive_vdot_and_ema(self) -> None:
        # 4주 뒤: 심박 148에서 6:40/km (테스트 때 6:54). 5분 워밍업 뒤 7분 → steady 스플릿 7개
        run = make_run("d1", RunKind.DAILY, datetime(2026, 10, 5, 7), [(300, 2.5, (120, 148)), (420, 2.5, 148)], rpe=3)
        delta = process_run(self.state, run, None, (), cfg)
        self.assertEqual(delta.passive_method, "hr_ratio")
        self.assertEqual(len(delta.analysis.steady_splits), 7)
        self.assertAlmostEqual(delta.vdot_passive / self.state.vdot_calib, 1.044, delta=0.001)
        self.assertAlmostEqual(delta.vdot_passive, 41.88, delta=TOL_VDOT)
        self.assertAlmostEqual(delta.vdot_after, 40.37, delta=TOL_VDOT)
        self.assertEqual(delta.confidence, Confidence.HIGH)
        self.assertNotIn("passive_drift_gt_2", delta.flags)
        self.assertAlmostEqual(delta.vdot_band_after[1] - delta.vdot_band_after[0], 3.0 * 0.95)

    def test_out_of_range_hr_gives_no_update(self) -> None:
        # 심박 175 (93% HRmax) 스플릿만 → steady 범위 밖 → 갱신 없음
        run = make_run("d2", RunKind.DAILY, datetime(2026, 10, 5, 7), [(300, 3.0, (150, 175)), (420, 3.0, 175)], rpe=6)
        delta = process_run(self.state, run, None, (), cfg)
        self.assertIsNone(delta.vdot_passive)
        self.assertEqual(delta.vdot_after, self.state.vdot)
        self.assertIn("no_update:insufficient_steady_splits", delta.flags)
        self.assertEqual(delta.confidence, Confidence.LOW)

    def _follow(self, prescription, rpe: float, *, pace_factor: float = 1.0, complete: float = 1.0):
        segs = []
        for s in prescription.segments:
            minutes = s.minutes * (complete if s.label in ("T", "I") else 1.0)
            segs.append((minutes * 60, 1000.0 / (s.pace_sec_km * pace_factor), None))
        return make_run("d3", RunKind.DAILY, datetime(2026, 10, 5, 7), segs, rpe=rpe, prescription_id="p1")

    def test_staircase_without_hr(self) -> None:
        state = self.state.replace(hr_vo2_baseline=None)
        presc = build_session(30, "Z4", state, cfg, prescription_id="p1")
        up = process_run(state, self._follow(presc, rpe=5), presc, (), cfg)
        self.assertEqual(up.passive_method, "staircase")
        self.assertAlmostEqual(up.vdot_after, 40.4, delta=1e-9)
        down = process_run(state, self._follow(presc, rpe=9), presc, (), cfg)
        self.assertAlmostEqual(down.vdot_after, 39.6, delta=1e-9)
        slow = process_run(state, self._follow(presc, rpe=5, pace_factor=1.06), presc, (), cfg)
        self.assertAlmostEqual(slow.vdot_after, 39.6, delta=1e-9)
        partial = process_run(state, self._follow(presc, rpe=5, complete=0.8), presc, (), cfg)
        self.assertAlmostEqual(partial.vdot_after, 39.6, delta=1e-9)
        neutral = process_run(state, self._follow(presc, rpe=7), presc, (), cfg)
        self.assertIsNone(neutral.vdot_passive)
        self.assertIn("no_update:staircase_neutral", neutral.flags)


if __name__ == "__main__":
    unittest.main()
