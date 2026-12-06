"""세션 빌더 규칙의 경계 케이스 (§6.2). 러너 A/B/C 표는 test_vectors.py."""

from __future__ import annotations

import unittest

from running_model.config import DEFAULT_CONFIG as cfg
from running_model.fixtures import runner_a_state
from running_model.schemas import Zone
from running_model.session_builder import INSUFFICIENT_TIME_Z3_FLAG, build_session, e_pct, i_volume_cap_km


class RuleTest(unittest.TestCase):
    def test_e_pct_steps_and_z1_offset(self) -> None:
        self.assertEqual(e_pct(45, Zone.Z2), 0.70)
        self.assertEqual(e_pct(46, Zone.Z2), 0.66)
        self.assertEqual(e_pct(76, Zone.Z2), 0.62)
        self.assertAlmostEqual(e_pct(30, Zone.Z1), 0.64)
        self.assertAlmostEqual(e_pct(90, Zone.Z1), 0.59)  # 하한

    def test_i_volume_cap(self) -> None:
        self.assertEqual(i_volume_cap_km(15), 2.0)      # 0.08×15=1.2 → 하한 2.0
        self.assertEqual(i_volume_cap_km(50), 4.0)
        self.assertEqual(i_volume_cap_km(200), 10.0)    # 상한 10km

    def test_weekly_increase_soft_flag_does_not_cut_distance(self) -> None:
        state = runner_a_state().replace(weekly_km_prev=10.0, weekly_km_cur=8.0)
        p = build_session(30, "Z2", state, cfg)  # 4.92km → 12.92 > 12.0
        self.assertIn("weekly_increase_gt_20pct", p.flags)
        self.assertAlmostEqual(p.dist_km, 4.92, delta=0.02)
        none_prev = build_session(30, "Z2", state.replace(weekly_km_prev=0.0), cfg)
        self.assertNotIn("weekly_increase_gt_20pct", none_prev.flags)

    def test_no_history_means_no_cap(self) -> None:
        p = build_session(60, "Z2", runner_a_state().replace(longest_30d_km=0.0), cfg)
        self.assertFalse(p.capped)
        self.assertAlmostEqual(p.total_min, 60.0)

    def test_tiny_z3_falls_back_to_z2(self) -> None:
        p = build_session(12, "Z3", runner_a_state(), cfg)
        self.assertEqual(p.zone, Zone.Z2)
        self.assertEqual(p.requested_zone, Zone.Z3)
        self.assertIn(INSUFFICIENT_TIME_Z3_FLAG, p.flags)

    def test_z1_session(self) -> None:
        p = build_session(30, "Z1", runner_a_state(), cfg)
        self.assertAlmostEqual(p.segments[0].pct_vdot, 0.64)
        self.assertEqual(p.segments[0].hr_bpm, 131)  # 0.64 → 0.697 × 188

    def test_invalid_time(self) -> None:
        with self.assertRaises(ValueError):
            build_session(0, "Z2", runner_a_state(), cfg)

    def test_cap_keeps_rep_length_for_intervals(self) -> None:
        # 반복 길이는 유지하고 개수만 줄이는지 (§6.3 ③)
        p = build_session(60, "Z5", runner_a_state(), cfg)
        reps = [s for s in p.segments if s.label == "I"]
        self.assertEqual(len(reps), 2)
        self.assertTrue(all(abs(s.minutes - 4.0) < 1e-9 for s in reps))


if __name__ == "__main__":
    unittest.main()
