"""§7.10 컴플라이언스 — 부록 A2 픽스처 3개 + 정렬·허용폭·라벨 경계 케이스."""

from __future__ import annotations

import unittest
from datetime import date, datetime

from running_model.adapter_watch import SessionMeta, adapt_watch_stream
from running_model.compliance import align_segments, judge_compliance
from running_model.config import DEFAULT_CONFIG as cfg
from running_model.fixtures import make_run, runner_a_state, runner_a_watch_scenarios
from running_model.post_run import analyze_run
from running_model.quality import clean_gps, clean_hr, normalize_samples
from running_model.schemas import Confidence, Device, PhoneEvent, RunKind
from running_model.session_builder import build_session

STATE = runner_a_state().replace(last_run_at=date(2026, 9, 12))


def fixture_analyses():
    rx = build_session(30, "Z4", STATE, cfg, prescription_id="p1")
    out = {}
    for name, (msgs, rpe) in runner_a_watch_scenarios(rx).items():
        meta = SessionMeta(user_id="runner-a", kind=RunKind.DAILY, tz_offset_min=540, prescription_id="p1", rpe_cr10=rpe)
        run = adapt_watch_stream(msgs, meta, cfg=cfg)
        out[name] = (run, analyze_run(run, rx, STATE, cfg))
    return rx, out


class FixtureTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.rx, cls.results = fixture_analyses()

    def test_scenario1_segments_and_verdict(self) -> None:
        run, a = self.results["s1_fast_t_pauses"]
        wu, t, cd = a.aligned
        self.assertEqual(a.alignment, "planned")
        self.assertAlmostEqual(wu.pace_dev, 0.0, delta=0.002)
        self.assertAlmostEqual(wu.completion, 1.0)
        self.assertAlmostEqual(wu.avg_hr, 149, delta=1)
        self.assertAlmostEqual(t.pace_dev, -0.0193, delta=0.001)   # T 2% 빠름
        self.assertAlmostEqual(t.actual_pace_sec_km, 299, delta=1)
        self.assertAlmostEqual(t.avg_hr, 183, delta=1)
        self.assertAlmostEqual(cd.completion, 0.998, delta=0.001)
        self.assertEqual(cd.user_pauses, 1)
        self.assertEqual(wu.tol, (-0.03, 0.15))
        self.assertEqual(t.tol, (-0.04, 0.04))
        self.assertTrue(all(sg.passed for sg in a.aligned))
        c = a.compliance
        self.assertAlmostEqual(c.score, 100.0)
        self.assertEqual(c.label, "계획대로")
        self.assertEqual(c.direction_tags, ())
        self.assertAlmostEqual(c.main_completion, 1.0)
        self.assertEqual(c.rpe_used, 6)
        self.assertEqual(c.confidence, Confidence.MEDIUM)  # planned 정렬 → 한 단계 낮춤

    def test_scenario2_as_planned(self) -> None:
        _, a = self.results["s2_as_planned"]
        self.assertAlmostEqual(a.compliance.score, 100.0)
        self.assertEqual(a.compliance.label, "계획대로")

    def test_scenario3_slow_and_truncated(self) -> None:
        run, a = self.results["s3_slow_truncated"]
        c = a.compliance
        self.assertAlmostEqual(c.score, 41.7, delta=0.5)
        self.assertEqual(c.label, "벗어남")
        self.assertEqual(c.direction_tags, ("cut_short", "too_slow"))
        self.assertAlmostEqual(c.main_completion, 0.80, delta=0.005)
        self.assertEqual(c.confidence, Confidence.LOW)  # planned + session_truncated
        wu, t, cd = a.aligned
        self.assertGreater(t.pace_dev, 0.04)
        self.assertFalse(t.passed)
        self.assertEqual(cd.completion, 0.0)
        self.assertEqual(cd.score, 0.0)
        self.assertIn("compliance:cut_short", a.flags)


class RuleTest(unittest.TestCase):
    def _run_following(self, rx, *, dev_by_label: dict[str, float] | None = None, cut_main_to: float | None = None,
                       pauses=(), rpe: float = 5, device: Device | None = None, events=()):
        segs = []
        for s in rx.segments:
            factor = 1.0 + (dev_by_label or {}).get(s.label, 0.0)          # 양수 = 느리게
            minutes = s.minutes * (cut_main_to if (cut_main_to is not None and s.label in ("T", "I", "M", "E")) else 1.0)
            segs.append((minutes * 60, 1000.0 / (s.pace_sec_km * factor), 150))
        run = make_run("r", RunKind.DAILY, datetime(2026, 9, 14, 7), segs, rpe=rpe, prescription_id=rx.prescription_id, pauses=pauses)
        if device or events:
            run = run.__class__(**{**run.__dict__, "device": device or run.device, "events": tuple(events)})
        return run

    def _aligned(self, rx, run):
        samples, _ = clean_hr(run.samples, cfg)
        samples, pauses, _ = clean_gps(samples, run.pauses, cfg, run.distance_source)
        samples = normalize_samples(samples, pauses)
        return align_segments(rx, run, samples, pauses, cfg)

    def test_easy_run_too_fast_fails_and_scores_down(self) -> None:
        rx = build_session(30, "Z2", STATE, cfg, prescription_id="p")
        run = self._run_following(rx, dev_by_label={"E": -0.06})  # 6% 빠르게 (허용 −3%)
        aligned, alignment = self._aligned(rx, run)
        c = judge_compliance(aligned, alignment, run.rpe_cr10, cfg)
        self.assertIn("too_fast", c.direction_tags)
        self.assertFalse(aligned[0].passed)
        self.assertAlmostEqual(c.score, 100 - 50 * (0.03 / 0.03), delta=2.0)  # 초과 3% / 허용폭 3% → 50점 근처
        self.assertEqual(c.label, "벗어남")

    def test_slow_within_wide_tolerance_passes_for_easy(self) -> None:
        rx = build_session(30, "Z2", STATE, cfg, prescription_id="p")
        run = self._run_following(rx, dev_by_label={"E": 0.08})  # 8% 느리게 (허용 +10%)
        aligned, alignment = self._aligned(rx, run)
        c = judge_compliance(aligned, alignment, run.rpe_cr10, cfg)
        self.assertEqual(c.label, "계획대로")
        self.assertEqual(c.direction_tags, ())

    def test_incomplete_main_set_when_run_ends_early(self) -> None:
        # planned 정렬은 사용자가 구간을 언제 바꿨는지 모른다(§7.10-④). 본세트 도중 러닝이 끝나면 T 완료율 7/15 → 미완료
        rx = build_session(30, "Z4", STATE, cfg, prescription_id="p")
        wu, t, _ = rx.segments
        run = make_run("early", RunKind.DAILY, datetime(2026, 9, 14, 7),
                       [(wu.minutes * 60, 1000.0 / wu.pace_sec_km, 150), (7 * 60, 1000.0 / t.pace_sec_km, 170)],
                       rpe=5, prescription_id="p")
        aligned, alignment = self._aligned(rx, run)
        c = judge_compliance(aligned, alignment, run.rpe_cr10, cfg)
        self.assertEqual(c.label, "미완료")
        self.assertIn("cut_short", c.direction_tags)
        self.assertAlmostEqual(c.main_completion, 7 / 15, delta=0.01)
        self.assertEqual(aligned[2].completion, 0.0)

    def test_shortened_main_set_under_planned_alignment_reads_as_deviation(self) -> None:
        # 사용자가 T를 절반만 뛰고 CD로 넘어가면 planned 정렬은 T 창에 CD 페이스가 섞여 too_slow 로 읽는다 → 이벤트 정렬 필요
        rx = build_session(30, "Z4", STATE, cfg, prescription_id="p")
        run = self._run_following(rx, cut_main_to=0.5)
        aligned, alignment = self._aligned(rx, run)
        c = judge_compliance(aligned, alignment, run.rpe_cr10, cfg)
        self.assertEqual(alignment, "planned")
        self.assertIn("too_slow", c.direction_tags)
        self.assertNotEqual(c.label, "계획대로")

    def test_jog_not_judged_and_interval_reps_individual(self) -> None:
        rx = build_session(30, "Z5", STATE, cfg, prescription_id="p")
        run = self._run_following(rx, dev_by_label={"jog": 0.5})  # 조깅은 걷기 허용
        aligned, alignment = self._aligned(rx, run)
        jogs = [sg for sg in aligned if sg.label == "jog"]
        self.assertTrue(jogs and all(sg.passed is None and sg.tol is None for sg in jogs))
        c = judge_compliance(aligned, alignment, run.rpe_cr10, cfg)
        self.assertEqual(c.label, "계획대로")
        self.assertEqual(len([sg for sg in aligned if sg.label == "I"]), 3)

    def test_manual_distance_judges_completion_only(self) -> None:
        rx = build_session(30, "Z4", STATE, cfg, prescription_id="p")
        run = self._run_following(rx, dev_by_label={"T": 0.20}, device=Device(distance_source="manual"))
        aligned, alignment = self._aligned(rx, run)
        c = judge_compliance(aligned, alignment, run.rpe_cr10, cfg, distance_source="manual")
        self.assertEqual(c.label, "계획대로")
        self.assertEqual(c.direction_tags, ())
        self.assertTrue(all(sg.passed for sg in aligned))

    def test_events_alignment_uses_phone_boundaries(self) -> None:
        rx = build_session(30, "Z4", STATE, cfg, prescription_id="p")
        # 사용자가 WU를 2분 일찍 끊고 T를 시작 → 이벤트 경계로 자르면 T는 17분(완료율 1.0 상한), WU는 6분(0.75 < 0.8)
        events = [PhoneEvent("segment_start", 0.0, 0), PhoneEvent("segment_end", 360.0, 0),
                  PhoneEvent("segment_start", 360.0, 1), PhoneEvent("segment_end", 1380.0, 1),
                  PhoneEvent("segment_start", 1380.0, 2), PhoneEvent("segment_end", 1800.0, 2)]
        run = self._run_following(rx, events=events)
        aligned, alignment = self._aligned(rx, run)
        self.assertEqual(alignment, "events")
        self.assertAlmostEqual(aligned[0].actual_min, 6.0)
        self.assertAlmostEqual(aligned[0].completion, 0.75)
        self.assertFalse(aligned[0].passed)
        self.assertAlmostEqual(aligned[1].completion, 1.0)
        c = judge_compliance(aligned, alignment, run.rpe_cr10, cfg)
        self.assertEqual(c.confidence, Confidence.HIGH)
        self.assertEqual(c.label, "계획대로")  # WU 미달은 보조 가중 0.3에서만 감점

    def test_paused_often_tag(self) -> None:
        from running_model.schemas import Pause
        rx = build_session(30, "Z4", STATE, cfg, prescription_id="p")
        pauses = [Pause(600, 610, "user"), Pause(900, 910, "user")]  # 본세트(T: 8~23분) 안 수동 정지 2회
        run = self._run_following(rx, pauses=pauses)
        aligned, alignment = self._aligned(rx, run)
        self.assertEqual(aligned[1].user_pauses, 2)
        c = judge_compliance(aligned, alignment, run.rpe_cr10, cfg)
        self.assertIn("paused_often", c.direction_tags)


if __name__ == "__main__":
    unittest.main()
