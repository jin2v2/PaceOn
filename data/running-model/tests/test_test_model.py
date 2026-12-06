"""모듈 A 분기·플래그·재테스트 테스트 (§4.5, §4.6, §7.9)."""

from __future__ import annotations

import unittest
from datetime import datetime, timedelta

from running_model.config import DEFAULT_CONFIG as cfg
from running_model.core.formulas import vdot_from_effort
from running_model.fixtures import RUNNER_A_PROFILE, make_run, runner_a_tests
from running_model.schemas import Confidence, Pause, RunKind, TestInvalidError, Tier, UserProfile
from running_model.test_model import (
    effort_window,
    init_state_from_tests,
    retest_from_12min,
    summarize_r1,
    validate_r1,
)


class BranchTest(unittest.TestCase):
    def test_walking_r1_requires_both_effort_tests(self) -> None:
        r1 = make_run("w", RunKind.TEST_EASY20, datetime(2026, 9, 1, 7),
                      [(600, 2.4, 140), (300, 1.2, 120), (300, 2.4, 140)], rpe=4)
        self.assertFalse(summarize_r1(r1, cfg).continuous)
        _, r2, r3 = runner_a_tests()
        for runs in ([r1], [r1, r2], [r1, r3], [r1, r1, r1]):
            with self.subTest(kinds=[run.kind for run in runs]), self.assertRaises(TestInvalidError):
                init_state_from_tests(RUNNER_A_PROFILE, runs, cfg)
        state = init_state_from_tests(RUNNER_A_PROFILE, [r1, r2, r3], cfg)
        self.assertEqual(state.tier, Tier.BEGINNER)
        self.assertIn("easy20_not_continuous", state.flags)
        self.assertAlmostEqual(state.vdot, (vdot_from_effort(1380, 6) + vdot_from_effort(2600, 12)) / 2)
        self.assertEqual(state.hrmax, 188)
        self.assertIsNotNone(state.hr_vo2_baseline)
        self.assertIsNotNone(state.cs_mps)
        self.assertEqual(state.last_test_at, r3.started_date)

    def test_walking_r1_without_hr_never_uses_default_vdot(self) -> None:
        r1 = make_run("w", RunKind.TEST_EASY20, datetime(2026, 9, 1, 7),
                      [(600, 2.4, None), (300, 1.2, None), (300, 2.4, None)], rpe=4)
        with self.assertRaises(TestInvalidError):
            init_state_from_tests(RUNNER_A_PROFILE, [r1], cfg)
        _, r2, r3 = runner_a_tests(with_hr=False)
        state = init_state_from_tests(RUNNER_A_PROFILE, [r1, r2, r3], cfg)
        self.assertAlmostEqual(state.vdot, 40.1, delta=0.05)
        self.assertNotIn("vdot_default_beginner", state.flags)
        self.assertIsNone(state.hr_vo2_baseline)

    def test_each_initial_test_kind_is_required(self) -> None:
        tests = runner_a_tests()
        for missing in range(3):
            with self.subTest(missing=tests[missing].kind), self.assertRaises(TestInvalidError):
                init_state_from_tests(RUNNER_A_PROFILE, tests[:missing] + tests[missing + 1:], cfg)

    def test_incomplete_r1_cannot_initialize_even_with_r2_and_r3(self) -> None:
        _, r2, r3 = runner_a_tests()
        short = make_run("short", RunKind.TEST_EASY20, datetime(2026, 9, 1, 7),
                         [(600, 2.4, 140)], rpe=4)
        with self.assertRaises(TestInvalidError) as error:
            init_state_from_tests(RUNNER_A_PROFILE, [short, r2, r3], cfg)
        self.assertEqual("TEST_EASY20_INCOMPLETE", error.exception.reason_code)

    def test_r1_without_distance_requires_retry(self) -> None:
        from dataclasses import replace
        r1, r2, r3 = runner_a_tests()
        r1 = replace(r1, samples=(), distance_m=0, duration_s=1200)
        with self.assertRaises(TestInvalidError) as error:
            init_state_from_tests(RUNNER_A_PROFILE, [r1, r2, r3], cfg)
        self.assertEqual("TEST_EASY20_INPUT_INCOMPLETE", error.exception.reason_code)

    def test_continuous_r1_alone_does_not_skip_max_tests(self) -> None:
        r1 = runner_a_tests()[0]
        with self.assertRaises(TestInvalidError):
            init_state_from_tests(RUNNER_A_PROFILE, [r1], cfg)

    def test_no_hr_user(self) -> None:
        state = init_state_from_tests(RUNNER_A_PROFILE, runner_a_tests(with_hr=False), cfg)
        self.assertAlmostEqual(state.vdot, 40.1, delta=0.05)
        self.assertIsNone(state.hrmax_obs)
        self.assertEqual(state.hrmax, 184)
        self.assertIsNone(state.hr_vo2_baseline)
        self.assertEqual(state.confidence, Confidence.HIGH)
        self.assertEqual(state.load.trimp_edwards_7d, 0.0)

    def test_missing_r2_after_continuous_r1_is_an_error(self) -> None:
        r1, _, r3 = runner_a_tests()
        with self.assertRaises(TestInvalidError):
            init_state_from_tests(RUNNER_A_PROFILE, [r1, r3], cfg)
        with self.assertRaises(TestInvalidError):
            init_state_from_tests(RUNNER_A_PROFILE, [r3], cfg)


class FlagTest(unittest.TestCase):
    def test_submax_rpe_lowers_confidence_and_widens_band(self) -> None:
        r1, r2, r3 = runner_a_tests()
        r3 = make_run("A-R3", RunKind.TEST_12MIN, r3.started_at,
                      [(600, 2.2, (110, 140)), (660, 2600 / 720, (160, 186)), (60, 2600 / 720, 188), (300, 2.0, (175, 130))],
                      rpe=6, effort_start_s=600)
        state = init_state_from_tests(RUNNER_A_PROFILE, [r1, r2, r3], cfg)
        self.assertEqual(list(state.flags), ["submax_rpe"])
        self.assertEqual(state.confidence, Confidence.MEDIUM)
        self.assertEqual(state.vdot_band, (state.vdot - 2.5, state.vdot + 2.5))

    def test_vdot_mismatch(self) -> None:
        r1, _, r3 = runner_a_tests()
        r2 = make_run("A-R2", RunKind.TEST_6MIN, datetime(2026, 9, 4, 7),
                      [(600, 2.2, (110, 140)), (360, 1500 / 360, (160, 182)), (300, 2.0, (170, 130))],
                      rpe=9, effort_start_s=600)
        state = init_state_from_tests(RUNNER_A_PROFILE, [r1, r2, r3], cfg)
        self.assertIn("vdot_mismatch", state.flags)
        self.assertNotIn("d_prime_out_of_range", state.flags)
        self.assertEqual(state.confidence, Confidence.MEDIUM)

    def test_pacing_fail_and_submax_hr(self) -> None:
        r1, r2, _ = runner_a_tests()
        # 앞 3분 4.0 m/s, 뒤 3분 3.0 m/s (33% 차) / 최고 심박 150 < 0.85 × 184.2
        r3 = make_run("A-R3", RunKind.TEST_12MIN, datetime(2026, 9, 7, 7),
                      [(600, 2.2, 120), (180, 4.0, 150), (360, 3.4, 150), (180, 3.0, 150), (300, 2.0, 130)],
                      rpe=9, effort_start_s=600)
        state = init_state_from_tests(RUNNER_A_PROFILE, [r1, r2, r3], cfg)
        self.assertIn("pacing_fail_12", state.flags)
        self.assertIn("submax_hr", state.flags)
        self.assertEqual(state.confidence, Confidence.LOW)

    def test_easy_not_easy_and_bmi(self) -> None:
        r1, r2, r3 = runner_a_tests()
        r1 = make_run("A-R1", RunKind.TEST_EASY20, r1.started_at, [(300, 2900 / 1200, (140, 160)), (900, 2900 / 1200, 160)], rpe=5)
        heavy = UserProfile("runner-a", 34, 175, 95)
        state = init_state_from_tests(heavy, [r1, r2, r3], cfg)
        self.assertIn("easy_not_easy", state.flags)
        self.assertIn("bmi_high", state.flags)
        self.assertEqual(state.confidence, Confidence.MEDIUM)  # bmi_high는 신뢰도 계산 제외

    def test_incomplete_or_paused_effort_is_invalid(self) -> None:
        r1, r2, _ = runner_a_tests()
        short = make_run("A-R3", RunKind.TEST_12MIN, datetime(2026, 9, 7, 7),
                         [(600, 2.2, 120), (500, 3.6, 170)], rpe=9, effort_start_s=600)
        with self.assertRaises(TestInvalidError) as incomplete:
            init_state_from_tests(RUNNER_A_PROFILE, [r1, r2, short], cfg)
        self.assertEqual("TEST_EFFORT_INCOMPLETE", incomplete.exception.reason_code)
        r3 = runner_a_tests()[2]
        paused = make_run("A-R3", RunKind.TEST_12MIN, r3.started_at,
                          [(600, 2.2, 120), (720, 3.6, 170), (300, 2.0, 130)],
                          rpe=9, effort_start_s=600, pauses=[Pause(900, 931)])
        with self.assertRaises(TestInvalidError) as paused_error:
            init_state_from_tests(RUNNER_A_PROFILE, [r1, r2, paused], cfg)
        self.assertEqual("TEST_EFFORT_PAUSED", paused_error.exception.reason_code)

    def test_missing_samples_with_mismatched_effort_has_a_stable_reason(self) -> None:
        from dataclasses import replace
        from running_model.test_model import effort_window
        run = replace(runner_a_tests()[1], samples=())
        with self.assertRaises(TestInvalidError) as error:
            effort_window(run, 6)
        self.assertEqual("TEST_EFFORT_INPUT_INCOMPLETE", error.exception.reason_code)


class RetestTest(unittest.TestCase):
    def test_retest_refixes_calib_and_keeps_old_anchor_without_daily_runs(self) -> None:
        runs = runner_a_tests()
        state = init_state_from_tests(RUNNER_A_PROFILE, runs, cfg)
        at = datetime(2026, 10, 5, 7)
        retest = make_run("A-RT", RunKind.RETEST_12MIN, at,
                          [(600, 2.2, (110, 140)), (660, 2700 / 720, (160, 188)), (60, 2700 / 720, 190), (300, 2.0, (175, 130))],
                          rpe=9, effort_start_s=600)
        new = retest_from_12min(state, retest, tuple(runs), cfg)
        self.assertAlmostEqual(new.vdot, vdot_from_effort(2700, 12), delta=1e-9)
        self.assertEqual(new.vdot_calib, new.vdot)
        self.assertEqual(new.hrmax_obs, 190)
        self.assertEqual(new.hrmax, 190)
        self.assertEqual(new.last_test_at, at.date())
        self.assertEqual(new.next_test_due_at, at.date() + timedelta(days=28))
        self.assertEqual(new.vdot_changes, ())
        assert new.hr_vo2_baseline is not None and state.hr_vo2_baseline is not None
        self.assertEqual(new.hr_vo2_baseline.anchor_low, state.hr_vo2_baseline.anchor_low)
        self.assertEqual(new.hr_vo2_baseline.anchor_high[0], 190.0)
        self.assertEqual(new.confidence, Confidence.HIGH)
        self.assertEqual(new.cs_mps, state.cs_mps)  # 6분 테스트가 없으니 CS는 유지


def _stopped_run(kind, started_at, *, effort_s, distance_m, hr, stops=(), user_pauses=(), lead=None, tail=None,
                 effort_start_s=0.0, rpe=9):
    """노력 구간에 멈춤을 넣은 1Hz 러닝.

    ``stops``(구간 오프셋, 초)는 버튼 없이 선 시간이라 워치 시간에 포함되고, ``user_pauses``는 버튼 정지라 워치 시간
    밖이어서 그만큼 더 뛴다. 달린 거리는 ``distance_m``에 맞춘다."""
    events = sorted([(o, s, False) for o, s in stops] + [(o, s, True) for o, s in user_pauses])
    speed = distance_m / (effort_s - sum(s for _, s in stops))
    segments, pauses = ([lead] if lead else []), []
    wall, cursor = (lead[0] if lead else 0), 0
    for offset, seconds, button in events:
        segments += [(offset - cursor, speed, hr), (seconds, 0.0, hr)]
        wall += offset - cursor
        if button:
            pauses.append(Pause(wall, wall + seconds, "user"))
        cursor = offset if button else offset + seconds
        wall += seconds
    segments.append((effort_s - cursor, speed, hr))
    if tail:
        segments.append(tail)
    return make_run(f"{kind.value}-stopped", kind, started_at, segments, rpe=rpe,
                    effort_start_s=effort_start_s, pauses=pauses)


def _r1(stops=(), user_pauses=(), *, at=datetime(2026, 9, 1, 7), active_s=1200):
    return _stopped_run(RunKind.TEST_EASY20, at, effort_s=active_s, distance_m=2900 * active_s / 1200, hr=148,
                        stops=stops, user_pauses=user_pauses, rpe=3)


def _r2(stops=(), *, at=datetime(2026, 9, 4, 7)):
    return _stopped_run(RunKind.TEST_6MIN, at, effort_s=360, distance_m=1380, hr=180, stops=stops,
                        lead=(600, 2.2, (110, 140)), tail=(300, 2.0, (170, 130)), effort_start_s=600)


def _r3(stops=(), user_pauses=(), *, at=datetime(2026, 9, 7, 7), kind=RunKind.TEST_12MIN):
    return _stopped_run(kind, at, effort_s=720, distance_m=2600, hr=186, stops=stops, user_pauses=user_pauses,
                        lead=(600, 2.2, (110, 140)), tail=(300, 2.0, (175, 130)), effort_start_s=600)


class PauseToleranceTest(unittest.TestCase):
    def test_effort_stops_within_tolerance_count_toward_it(self) -> None:
        self.assertEqual(effort_window(_r3(), 12, cfg).paused_s, 0.0)
        for stops, paused in (([(300, 30)], 30.0), ([(200, 12), (400, 15)], 27.0)):
            with self.subTest(stops=stops):
                self.assertEqual(effort_window(_r3(stops), 12, cfg).paused_s, paused)

    def test_effort_stops_beyond_tolerance_are_invalid(self) -> None:
        for stops in ([(300, 31)], [(200, 12), (400, 20)]):
            with self.subTest(stops=stops):
                with self.assertRaises(TestInvalidError) as error:
                    effort_window(_r3(stops), 12, cfg)
                self.assertEqual("TEST_EFFORT_PAUSED", error.exception.reason_code)

    def test_button_pause_counts_toward_effort_tolerance(self) -> None:
        self.assertEqual(effort_window(_r3(user_pauses=[(300, 20)]), 12, cfg).paused_s, 20.0)
        with self.assertRaises(TestInvalidError) as error:
            effort_window(_r3([(500, 11)], [(300, 20)]), 12, cfg)
        self.assertEqual("TEST_EFFORT_PAUSED", error.exception.reason_code)

    def test_six_minute_effort_uses_the_same_tolerance(self) -> None:
        self.assertEqual(effort_window(_r2([(150, 30)]), 6, cfg).paused_s, 30.0)
        with self.assertRaises(TestInvalidError) as error:
            effort_window(_r2([(150, 31)]), 6, cfg)
        self.assertEqual("TEST_EFFORT_PAUSED", error.exception.reason_code)

    def test_easy20_button_pause_stays_outside_the_tolerance(self) -> None:
        summary = validate_r1(_r1(user_pauses=[(600, 180)]), cfg)
        self.assertEqual(summary.paused_s, 0.0)
        self.assertTrue(summary.continuous)

    def test_easy20_stops_without_button_use_the_tolerance(self) -> None:
        summary = validate_r1(_r1([(600, 25)]), cfg)
        self.assertEqual(summary.paused_s, 25.0)
        self.assertTrue(summary.continuous)
        for stops in ([(600, 31)], [(300, 12), (800, 19)]):
            with self.subTest(stops=stops):
                with self.assertRaises(TestInvalidError) as error:
                    validate_r1(_r1(stops), cfg)
                self.assertEqual("TEST_EASY20_PAUSED", error.exception.reason_code)

    def test_easy20_stop_right_before_button_pause_still_counts_as_stop(self) -> None:
        # 서 있다가 버튼을 누르면 두 구간이 한 정지로 합쳐지지만, 버튼 전 20초는 워치가 활동으로 셌다
        summary = validate_r1(_r1([(600, 20)], [(620, 60)]), cfg)
        self.assertEqual(summary.paused_s, 20.0)
        self.assertTrue(summary.completed)

    def test_easy20_short_of_time_is_still_incomplete(self) -> None:
        with self.assertRaises(TestInvalidError) as error:
            validate_r1(_r1(active_s=1180), cfg)
        self.assertEqual("TEST_EASY20_INCOMPLETE", error.exception.reason_code)

    def test_tolerated_stop_lowers_confidence_once(self) -> None:
        r1, r2, _ = runner_a_tests()
        clean = init_state_from_tests(RUNNER_A_PROFILE, [r1, r2, _r3()], cfg)
        self.assertNotIn("test_paused", clean.flags)
        self.assertEqual(clean.confidence, Confidence.HIGH)
        stopped = init_state_from_tests(RUNNER_A_PROFILE, [_r1([(600, 20)]), r2, _r3([(300, 20)])], cfg)
        self.assertEqual(list(stopped.flags).count("test_paused"), 1)
        self.assertEqual(stopped.confidence, Confidence.MEDIUM)

    def test_retest_accepts_a_tolerated_stop(self) -> None:
        tests = runner_a_tests()
        state = init_state_from_tests(RUNNER_A_PROFILE, tests, cfg)
        at = datetime(2026, 11, 8, 7)
        new = retest_from_12min(state, _r3([(300, 20)], at=at, kind=RunKind.RETEST_12MIN), tuple(tests), cfg)
        self.assertIn("test_paused", new.flags)
        self.assertEqual(new.confidence, Confidence.MEDIUM)
        with self.assertRaises(TestInvalidError) as error:
            retest_from_12min(state, _r3([(300, 31)], at=at, kind=RunKind.RETEST_12MIN), tuple(tests), cfg)
        self.assertEqual("TEST_EFFORT_PAUSED", error.exception.reason_code)


if __name__ == "__main__":
    unittest.main()
