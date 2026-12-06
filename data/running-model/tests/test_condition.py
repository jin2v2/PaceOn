"""§7.11 심박 상태 지표 — 부록 A2 픽스처 + 미산출 사유 + 패시브 VDOT 제외 연결."""

from __future__ import annotations

import unittest
from datetime import date, datetime

from running_model.adapter_watch import SessionMeta, adapt_watch_stream
from running_model.config import DEFAULT_CONFIG as cfg
from running_model.fixtures import make_run, runner_a_state, runner_a_watch_scenarios
from running_model.post_run import analyze_run, process_run
from running_model.schemas import Confidence, RunKind
from running_model.session_builder import build_session

STATE = runner_a_state().replace(last_run_at=date(2026, 9, 12))


def fixture_runs():
    rx = build_session(30, "Z4", STATE, cfg, prescription_id="p1")
    out = {}
    for name, (msgs, rpe) in runner_a_watch_scenarios(rx).items():
        meta = SessionMeta(user_id="runner-a", kind=RunKind.DAILY, tz_offset_min=540, prescription_id="p1", rpe_cr10=rpe)
        out[name] = adapt_watch_stream(msgs, meta, cfg=cfg)
    return rx, out


class FixtureTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.rx, cls.runs = fixture_runs()

    def test_scenario1_slightly_high(self) -> None:
        a = analyze_run(self.runs["s1_fast_t_pauses"], self.rx, STATE, cfg)
        c = a.condition
        self.assertAlmostEqual(c.hr_cost_ratio, 1.033, delta=0.002)
        self.assertAlmostEqual(c.decoupling_pct, -1.7, delta=0.3)
        self.assertEqual(c.label, "조금 높음")
        self.assertFalse(c.excluded_from_vdot)
        self.assertEqual(c.confidence, Confidence.HIGH)
        self.assertIn("condition:조금 높음", a.flags)

    def test_scenario2_usual(self) -> None:
        a = analyze_run(self.runs["s2_as_planned"], self.rx, STATE, cfg)
        self.assertAlmostEqual(a.condition.hr_cost_ratio, 0.993, delta=0.002)
        self.assertEqual(a.condition.label, "평소 수준")
        delta = process_run(STATE, self.runs["s2_as_planned"], self.rx, (), cfg)
        self.assertEqual(delta.passive_method, "hr_ratio")  # 평소 수준이면 A경로 갱신 진행

    def test_scenario3_high_excludes_passive_vdot(self) -> None:
        run = self.runs["s3_slow_truncated"]
        delta = process_run(STATE, run, self.rx, (), cfg)
        c = delta.analysis.condition
        self.assertAlmostEqual(c.hr_cost_ratio, 1.073, delta=0.002)
        self.assertEqual(c.label, "높음")
        self.assertTrue(c.excluded_from_vdot)
        self.assertIsNone(delta.vdot_passive)
        self.assertIn("no_update:condition_high", delta.flags)
        self.assertIn("condition:높음", delta.flags)
        self.assertEqual(delta.vdot_after, STATE.vdot)


class ReasonTest(unittest.TestCase):
    def test_no_hr_and_low_quality_reasons(self) -> None:
        run = make_run("n", RunKind.DAILY, datetime(2026, 9, 14, 7), [(900, 2.5, None)], rpe=4)
        a = analyze_run(run, None, STATE, cfg)
        self.assertIsNone(a.condition.label)
        self.assertEqual(a.condition.reason, "no_hr")
        low = make_run("l", RunKind.DAILY, datetime(2026, 9, 14, 7), [(600, 2.5, 150), (300, 2.5, None)], rpe=4)
        self.assertEqual(analyze_run(low, None, STATE, cfg).condition.reason, "hr_quality_low")

    def test_no_baseline(self) -> None:
        run = make_run("b", RunKind.DAILY, datetime(2026, 9, 14, 7), [(900, 2.5, 150)], rpe=4)
        a = analyze_run(run, None, STATE.replace(hr_vo2_baseline=None), cfg)
        self.assertEqual(a.condition.reason, "no_baseline")

    def test_too_short_run(self) -> None:
        run = make_run("s", RunKind.DAILY, datetime(2026, 9, 14, 7), [(120, 2.5, 150)], rpe=4)
        a = analyze_run(run, None, STATE, cfg)
        self.assertEqual(a.condition.reason, "insufficient_steady_hr")

    def test_free_run_without_prescription_is_assessed_whole(self) -> None:
        # 처방 없음 → 전체를 한 세그먼트로(첫 90초 제외). 6:40/km 의 기대 심박 ≈ 151 → 148 이면 평소 수준, 140 이면 낮음
        run = make_run("f", RunKind.DAILY, datetime(2026, 9, 14, 7), [(300, 2.5, (120, 148)), (600, 2.5, 148)], rpe=3)
        a = analyze_run(run, None, STATE, cfg)
        self.assertAlmostEqual(a.condition.hr_cost_ratio, 148 / 150.7, delta=0.005)
        self.assertEqual(a.condition.label, "평소 수준")
        low = make_run("f2", RunKind.DAILY, datetime(2026, 9, 14, 7), [(300, 2.5, (120, 140)), (600, 2.5, 140)], rpe=3)
        a = analyze_run(low, None, STATE, cfg)
        self.assertLess(a.condition.hr_cost_ratio, 0.97)
        self.assertEqual(a.condition.label, "낮음")
        self.assertGreaterEqual(a.condition.sample_count, cfg.CONDITION_MIN_SAMPLES)

    def test_drift_alone_makes_high(self) -> None:
        # 같은 페이스에서 심박이 계속 오름 → 비율은 평소지만 드리프트 > 5% → 높음
        run = make_run("d", RunKind.DAILY, datetime(2026, 9, 14, 7), [(300, 2.5, (120, 138)), (900, 2.5, (138, 165))], rpe=5)
        a = analyze_run(run, None, STATE, cfg)
        self.assertGreater(a.condition.decoupling_pct, 5.0)
        self.assertEqual(a.condition.label, "높음")


if __name__ == "__main__":
    unittest.main()
