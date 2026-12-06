"""모듈 D 규칙 단위 테스트 (§7.5~7.9)."""

from __future__ import annotations

import unittest
from datetime import date, datetime, timedelta

from running_model.config import DEFAULT_CONFIG as cfg
from running_model.fixtures import make_run, runner_a_state
from running_model.post_run import apply_delta, apply_detraining, process_run, rate_limited_delta
from running_model.schemas import Confidence, Pause, RunKind, VdotChange, Zone
from running_model.session_builder import build_session

D0 = date(2026, 10, 5)
T0 = datetime(2026, 10, 5, 7)


def easy_run(run_id: str, at: datetime, minutes: float = 30, hr=148, speed: float = 2.5, rpe: float = 3,
             prescription_id: str | None = None):
    return make_run(run_id, RunKind.DAILY, at, [(300, speed, (120, hr) if hr else None), ((minutes - 5) * 60, speed, hr)],
                    rpe=rpe, prescription_id=prescription_id)


class RateLimitTest(unittest.TestCase):
    def test_clips_against_14d_budget(self) -> None:
        changes = (VdotChange(D0 - timedelta(days=3), 0.8),)
        allowed, limited = rate_limited_delta(0.5, changes, D0, cfg)
        self.assertAlmostEqual(allowed, 0.2)
        self.assertTrue(limited)
        allowed, limited = rate_limited_delta(-0.3, changes, D0, cfg)
        self.assertAlmostEqual(allowed, -0.3)
        self.assertFalse(limited)
        old = (VdotChange(D0 - timedelta(days=20), 0.9),)  # 창 밖은 무시
        self.assertEqual(rate_limited_delta(0.5, old, D0, cfg), (0.5, False))
        neg = (VdotChange(D0 - timedelta(days=1), -0.9),)
        allowed, limited = rate_limited_delta(-0.3, neg, D0, cfg)
        self.assertAlmostEqual(allowed, -0.1)
        self.assertTrue(limited)


class DetrainingTest(unittest.TestCase):
    def test_factor_and_floor(self) -> None:
        state = runner_a_state().replace(vdot=40.0, vdot_band=(38.5, 41.5))
        s3, flags = apply_detraining(state, 21, D0, cfg)
        self.assertAlmostEqual(s3.vdot, 40.0 * 0.98)
        self.assertAlmostEqual(s3.vdot_band[0], 38.5 - 0.8)
        self.assertEqual(s3.next_test_due_at, D0)
        self.assertIn("detraining_applied:3w", flags)
        s10, _ = apply_detraining(state, 70, D0, cfg)
        self.assertAlmostEqual(s10.vdot, 36.0)  # 하한 0.90
        s2, _ = apply_detraining(state, 14, D0, cfg)
        self.assertAlmostEqual(s2.vdot, 40.0)  # 2주 = 감쇠 0

    def test_process_run_applies_gap_before_estimating(self) -> None:
        state = runner_a_state().replace(last_run_at=D0 - timedelta(days=28))
        delta = process_run(state, easy_run("g", T0), None, (), cfg)
        self.assertIn("detraining_applied:4w", delta.flags)
        self.assertIn("retest_due_gap", delta.flags)
        self.assertEqual(delta.next_test_due_at, D0)
        self.assertLess(delta.vdot_after, state.vdot)  # 감쇠(−4%)가 EMA 상승(+0.27)보다 큼
        self.assertEqual(delta.vdot_changes_after[-1].at, D0)  # 감쇠 자체는 원장에 없음, EMA 변화만


class HrmaxUpdateTest(unittest.TestCase):
    def test_sustained_higher_peak_updates_hrmax(self) -> None:
        state = runner_a_state().replace(last_run_at=D0 - timedelta(days=2))
        run = make_run("h", RunKind.DAILY, T0, [(300, 3.0, (140, 175)), (600, 3.0, 175), (20, 3.5, 192), (60, 2.0, 150)], rpe=8)
        delta = process_run(state, run, None, (), cfg)
        self.assertEqual(delta.hrmax_after, 192)
        self.assertEqual(delta.hrmax_obs_after, 192)
        self.assertIn("hrmax_updated:188->192", delta.flags)
        new_state = apply_delta(state, delta, cfg)
        self.assertEqual(new_state.hrmax, 192)
        self.assertEqual(new_state.last_run_at, D0)

    def test_short_spike_does_not_update(self) -> None:
        state = runner_a_state().replace(last_run_at=D0 - timedelta(days=2))
        run = make_run("h2", RunKind.DAILY, T0, [(300, 3.0, (140, 160)), (600, 3.0, 160), (3, 3.5, 200), (60, 2.0, 150)], rpe=6)
        delta = process_run(state, run, None, (), cfg)
        self.assertEqual(delta.hrmax_after, 188)


class FlagTest(unittest.TestCase):
    def setUp(self) -> None:
        self.state = runner_a_state().replace(last_run_at=D0 - timedelta(days=2))

    def test_hard_within_48h(self) -> None:
        presc = build_session(30, "Z4", self.state, cfg, prescription_id="p")
        state = self.state.replace(last_hard_run_at=T0 - timedelta(hours=30))
        run = easy_run("q", T0, hr=165, speed=3.2, rpe=6, prescription_id="p")
        delta = process_run(state, run, presc, (), cfg)
        self.assertIn("hard_within_48h", delta.flags)
        self.assertEqual(delta.last_hard_run_at, T0)
        # 편한 세션은 hard 이력을 바꾸지 않는다
        delta_easy = process_run(state, easy_run("e", T0), None, (), cfg)
        self.assertEqual(delta_easy.last_hard_run_at, state.last_hard_run_at)
        self.assertNotIn("hard_within_48h", delta_easy.flags)

    def test_weekly_increase_flag(self) -> None:
        # 지난주(9/28~10/4) 10km, 이번 주(10/5 월) 이 세션 포함 13km → +30%
        prior = (easy_run("w1", datetime(2026, 9, 29, 7), minutes=40, speed=2.5),   # 6.0km
                 easy_run("w2", datetime(2026, 10, 1, 7), minutes=26.67, speed=2.5))  # 4.0km
        run = easy_run("w3", T0, minutes=86.67, speed=2.5)  # 13.0km
        state = self.state.replace(longest_30d_km=20.0)
        delta = process_run(state, run, None, prior, cfg)
        self.assertIn("weekly_increase_gt_20pct", delta.flags)
        self.assertAlmostEqual(delta.weekly_km_prev, 10.0, delta=0.05)
        self.assertAlmostEqual(delta.weekly_km_cur, 13.0, delta=0.05)
        self.assertAlmostEqual(delta.longest_30d_km, 13.0, delta=0.05)
        self.assertGreater(delta.load.srpe_7d, 0)
        self.assertGreater(delta.load.trimp_edwards_7d, 0)
        self.assertGreater(delta.load.atl, delta.load.ctl)

    def test_retest_due_and_overdue(self) -> None:
        state = self.state.replace(last_test_at=D0 - timedelta(days=60), next_test_due_at=D0 - timedelta(days=32))
        delta = process_run(state, easy_run("r", T0), None, (), cfg)
        self.assertIn("retest_due", delta.flags)
        self.assertIn("retest_overdue", delta.flags)
        self.assertEqual(delta.next_test_due_at, D0 - timedelta(days=32))

    def test_passive_drift_triggers_retest(self) -> None:
        # 같은 심박 148에서 훨씬 빠른 5:20/km → ratio ≫ → |passive − calib| > 2
        run = easy_run("fast", T0, hr=148, speed=3.125, rpe=4)
        delta = process_run(self.state, run, None, (), cfg)
        self.assertIn("passive_drift_gt_2", delta.flags)
        self.assertEqual(delta.next_test_due_at, D0)
        self.assertTrue(delta.vdot_after <= self.state.vdot + 1.0 + 1e-9)  # 14일 상한

    def test_decoupling_filter_flag_and_condition_high_exclusion(self) -> None:
        # 같은 페이스에서 심박이 계속 오름: §7.3 드리프트 필터가 후반부를 버리고(플래그),
        # §7.11 상태 지표는 드리프트 > 5%로 '높음' → A경로 갱신 제외 (v0.2)
        run = make_run("dc", RunKind.DAILY, T0, [(300, 2.5, (120, 140)), (600, 2.5, (140, 165))], rpe=5)
        delta = process_run(self.state, run, None, (), cfg)
        self.assertIn("decoupling_gt_5pct", delta.flags)
        self.assertTrue(delta.analysis.decoupled)
        self.assertEqual(len(delta.analysis.steady_splits), 5)
        self.assertEqual(delta.analysis.condition.label, "높음")
        self.assertIn("no_update:condition_high", delta.flags)
        self.assertIsNone(delta.passive_method)
        self.assertEqual(delta.vdot_after, self.state.vdot)

    def test_hr_ratio_update_when_condition_usual(self) -> None:
        # 심박이 안정적(평소 수준)이면 A경로 갱신 진행
        run = make_run("ok", RunKind.DAILY, T0, [(300, 2.5, (120, 148)), (600, 2.5, 148)], rpe=3)
        delta = process_run(self.state, run, None, (), cfg)
        self.assertEqual(delta.passive_method, "hr_ratio")
        self.assertIn(delta.analysis.condition.label, ("낮음", "평소 수준"))
        self.assertTrue(any(f.startswith("condition:") for f in delta.flags))


class NoHrPathTest(unittest.TestCase):
    def setUp(self) -> None:
        self.state = runner_a_state().replace(last_run_at=D0 - timedelta(days=2), hr_vo2_baseline=None)

    def test_easy_prescription_without_hr_gives_no_update(self) -> None:
        presc = build_session(30, "Z2", self.state, cfg, prescription_id="p")
        run = easy_run("n", T0, hr=None, prescription_id="p")
        delta = process_run(self.state, run, presc, (), cfg)
        self.assertIsNone(delta.vdot_passive)
        self.assertIn("no_update:no_hr_and_no_quality_prescription", delta.flags)
        self.assertEqual(delta.confidence, Confidence.LOW)

    def test_low_hr_quality_falls_back_to_staircase(self) -> None:
        state = runner_a_state().replace(last_run_at=D0 - timedelta(days=2))
        presc = build_session(30, "Z4", state, cfg, prescription_id="p")
        segs = []
        for s in presc.segments:
            hr = 165 if s.label == "WU" else None  # 8/30분만 심박 → 유효율 27% → low
            segs.append((s.minutes * 60, 1000.0 / s.pace_sec_km, hr))
        run = make_run("lq", RunKind.DAILY, T0, segs, rpe=5, prescription_id="p")
        delta = process_run(state, run, presc, (), cfg)
        self.assertIn("hr_quality_low", delta.flags)
        self.assertEqual(delta.passive_method, "staircase")
        self.assertAlmostEqual(delta.vdot_after, state.vdot + cfg.STAIRCASE_UP)
        self.assertEqual(delta.confidence, Confidence.MEDIUM)

    def test_aligned_segments_respect_pauses(self) -> None:
        presc = build_session(30, "Z4", self.state, cfg, prescription_id="p")
        wu, t, cd = presc.segments
        wu_speed, t_speed, cd_speed = (1000.0 / s.pace_sec_km for s in presc.segments)
        # WU 도중 60초 정지(속도 0) → GPS 정지 감지 auto pause → 활동 시간축에서 세그먼트 경계 유지
        run = make_run("pz", RunKind.DAILY, T0,
                       [(240, wu_speed, None), (60, 0.0, None), (240, wu_speed, None),
                        (t.minutes * 60, t_speed, None), (cd.minutes * 60, cd_speed, None)],
                       rpe=5, prescription_id="p")
        delta = process_run(self.state, run, presc, (), cfg)
        self.assertEqual(delta.analysis.metrics.pause_count_auto, 1)
        actual_t = next(a for a in delta.analysis.aligned if a.label == "T")
        self.assertAlmostEqual(actual_t.actual_distance_m, t.distance_m, delta=t_speed * 1.5)
        self.assertAlmostEqual(actual_t.actual_min * 60, t.minutes * 60, delta=1.0)
        self.assertAlmostEqual(actual_t.completion, 1.0)
        self.assertEqual(delta.passive_method, "staircase")
        self.assertAlmostEqual(delta.vdot_after, self.state.vdot + cfg.STAIRCASE_UP)
        self.assertEqual(delta.analysis.compliance.label, "계획대로")


if __name__ == "__main__":
    unittest.main()
