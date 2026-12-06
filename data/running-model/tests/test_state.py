"""rebuild_state — 로그 재생이 순차 적용과 같고 결정적인지 (§0-4)."""

from __future__ import annotations

import unittest
from datetime import date, datetime, timedelta

from running_model.config import DEFAULT_CONFIG as cfg
from running_model.fixtures import RUNNER_A_PROFILE, make_run, runner_a_tests
from running_model.post_run import apply_delta, process_run
from running_model.schemas import RunKind, TestInvalidError
from running_model.session_builder import build_session
from running_model.state import initial_tests_complete, rebuild_state
from running_model.test_model import init_state_from_tests


def follow(prescription, run_id: str, at: datetime, hr_by_label: dict[str, int] | None, rpe: float):
    segs = []
    for s in prescription.segments:
        hr = None if hr_by_label is None else hr_by_label[s.label]
        segs.append((s.minutes * 60, 1000.0 / s.pace_sec_km, hr))
    return make_run(run_id, RunKind.DAILY, at, segs, rpe=rpe, prescription_id=prescription.prescription_id)


class RebuildStateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tests = runner_a_tests()  # 9/1, 9/4, 9/7
        self.state0 = init_state_from_tests(RUNNER_A_PROFILE, self.tests, cfg)
        self.p1 = build_session(30, "Z2", self.state0, cfg, prescription_id="p1")
        self.run1 = follow(self.p1, "d1", datetime(2026, 9, 9, 7), {"E": 146}, rpe=3)
        s1 = apply_delta(self.state0, process_run(self.state0, self.run1, self.p1, tuple(self.tests), cfg), cfg)
        self.p2 = build_session(30, "Z4", s1, cfg, prescription_id="p2")
        self.run2 = follow(self.p2, "d2", datetime(2026, 9, 11, 7), {"WU": 130, "T": 170, "CD": 135}, rpe=6)
        self.s2 = apply_delta(s1, process_run(s1, self.run2, self.p2, tuple(self.tests) + (self.run1,), cfg), cfg)

    def test_rebuild_matches_sequential_application(self) -> None:
        rebuilt = rebuild_state("runner-a", date(2026, 9, 11), RUNNER_A_PROFILE,
                                self.tests + [self.run1, self.run2], [self.p1, self.p2], cfg)
        self.assertAlmostEqual(rebuilt.vdot, self.s2.vdot)
        self.assertEqual(rebuilt.vdot_band, self.s2.vdot_band)
        self.assertEqual(rebuilt.hrmax, self.s2.hrmax)
        self.assertEqual(rebuilt.last_run_at, date(2026, 9, 11))
        self.assertEqual(rebuilt.last_hard_run_at, self.run2.started_at)
        self.assertAlmostEqual(rebuilt.longest_30d_km, self.s2.longest_30d_km)
        self.assertAlmostEqual(rebuilt.weekly_km_cur, self.s2.weekly_km_cur)
        self.assertEqual(rebuilt.load, self.s2.load)

    def test_rebuild_is_deterministic_and_order_independent(self) -> None:
        logs = self.tests + [self.run1, self.run2]
        a = rebuild_state("runner-a", date(2026, 9, 11), RUNNER_A_PROFILE, logs, [self.p1, self.p2], cfg)
        b = rebuild_state("runner-a", date(2026, 9, 11), RUNNER_A_PROFILE, list(reversed(logs)), [self.p2, self.p1], cfg)
        self.assertEqual(a, b)

    def test_as_of_before_tests_complete_raises(self) -> None:
        with self.assertRaises(TestInvalidError):
            rebuild_state("runner-a", date(2026, 9, 5), RUNNER_A_PROFILE, self.tests, [], cfg)

    def test_walking_r1_does_not_complete_the_initial_set_or_replay(self) -> None:
        walking = make_run("walking", RunKind.TEST_EASY20, self.tests[0].started_at,
                           [(600, 2.4, 140), (300, 1.2, 120), (300, 2.4, 140)], rpe=4)
        tests = [walking, *self.tests[1:]]
        for runs in ([], [walking], [walking] * 3, tests[:2], tests[1:], [walking, tests[2]]):
            with self.subTest(kinds=[r.kind for r in runs]):
                self.assertFalse(initial_tests_complete(runs))
                with self.assertRaises(TestInvalidError):
                    rebuild_state("runner-a", date(2026, 9, 7), RUNNER_A_PROFILE, runs, [], cfg)
        self.assertTrue(initial_tests_complete(tests))
        rebuilt = rebuild_state("runner-a", date(2026, 9, 7), RUNNER_A_PROFILE, tests, [], cfg)
        expected = init_state_from_tests(RUNNER_A_PROFILE, tests, cfg)
        self.assertEqual(rebuilt.vdot, expected.vdot)
        self.assertIsNotNone(rebuilt.hr_vo2_baseline)

    def test_as_of_filters_future_runs(self) -> None:
        early = rebuild_state("runner-a", date(2026, 9, 9), RUNNER_A_PROFILE,
                              self.tests + [self.run1, self.run2], [self.p1, self.p2], cfg)
        self.assertEqual(early.last_run_at, date(2026, 9, 9))
        self.assertIsNotNone(early.last_hard_run_at)  # R3(12분 최대)가 hard 이력

    def test_trailing_gap_applies_detraining_and_retest_flags(self) -> None:
        as_of = date(2026, 10, 16)  # 마지막 러닝 9/11 → 35일 공백(5주), 테스트 후 39일
        view = rebuild_state("runner-a", as_of, RUNNER_A_PROFILE,
                             self.tests + [self.run1, self.run2], [self.p1, self.p2], cfg)
        self.assertAlmostEqual(view.vdot, self.s2.vdot * (1 - 0.02 * 3))
        self.assertIn("detraining_applied:5w", view.flags)
        self.assertIn("retest_due", view.flags)
        self.assertEqual(view.next_test_due_at, as_of)
        self.assertEqual(view.longest_30d_km, 0.0)  # 30일 창에 러닝 없음
        self.assertEqual(view.weekly_km_cur, 0.0)

    def test_retest_in_log_refixes_state(self) -> None:
        retest = make_run("rt", RunKind.RETEST_12MIN, datetime(2026, 10, 5, 7),
                          [(600, 2.2, (110, 140)), (660, 2650 / 720, (160, 188)), (60, 2650 / 720, 189), (300, 2.0, (175, 130))],
                          rpe=9, effort_start_s=600)
        view = rebuild_state("runner-a", date(2026, 10, 5), RUNNER_A_PROFILE,
                             self.tests + [self.run1, self.run2, retest], [self.p1, self.p2], cfg)
        self.assertEqual(view.last_test_at, date(2026, 10, 5))
        self.assertEqual(view.hrmax_obs, 189)
        self.assertEqual(view.vdot_changes, ())
        self.assertEqual(view.next_test_due_at, date(2026, 10, 5) + timedelta(days=28))


if __name__ == "__main__":
    unittest.main()
