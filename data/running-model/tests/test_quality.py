"""§2.3 품질 필터·스플릿·§7.3 steady/드리프트 단위 테스트."""

from __future__ import annotations

import unittest

from running_model.config import DEFAULT_CONFIG as cfg
from running_model.fixtures import synth_samples
from running_model.quality import (
    best_km_split,
    clean_gps,
    clean_hr,
    dist_at,
    dist_at_active,
    drift_filter,
    half_up,
    hr_coverage,
    km_splits,
    make_chart_series,
    make_splits,
    moving_seconds,
    normalize_samples,
    ranking_curve,
    steady_splits,
    sustained_peak_hr,
    time_at_distance,
    walk_speed_threshold,
    walking_seconds,
    wall_time_for_moving,
)
from running_model.schemas import KmSplit, Pause, Quality, Sample, Split


class CleanHrTest(unittest.TestCase):
    def test_out_of_range_and_jump_removed_but_quality_ok(self) -> None:
        samples = list(synth_samples([(100, 3.0, 150)]))
        samples[10] = Sample(10.0, samples[10].dist_m, 250)   # 범위 밖
        samples[50] = Sample(50.0, samples[50].dist_m, 190)   # 40bpm/s 점프
        cleaned, quality = clean_hr(samples, cfg)
        self.assertEqual(quality, Quality.OK)
        self.assertIsNone(cleaned[10].hr)
        self.assertIsNone(cleaned[50].hr)
        self.assertEqual(cleaned[51].hr, 150)

    def test_low_ratio(self) -> None:
        # 뒤 40초 심박 없음 → 커버리지(창 10초) 70/100 = 0.70 → LOW. (30초 공백은 정확히 0.80 경계라 40초로 둠)
        samples = synth_samples([(60, 3.0, 150), (40, 3.0, None)])
        _, quality = clean_hr(samples, cfg)
        self.assertEqual(quality, Quality.LOW)

    def test_sparse_but_valid_readings_are_ok(self) -> None:
        # 실기기 케이던스: 심박은 3초마다 한 번만 새 측정, 나머지 샘플은 심박 없음 → 유효성 1.0, 커버리지 1.0 → OK
        samples = tuple(s if s.t_s % 3 == 0 else Sample(s.t_s, s.dist_m, None) for s in synth_samples([(120, 3.0, 150)]))
        cleaned, quality = clean_hr(samples, cfg)
        self.assertEqual(quality, Quality.OK)
        self.assertAlmostEqual(hr_coverage(cleaned, cfg), 1.0)
        self.assertEqual(sum(1 for s in cleaned if s.hr is not None), 41)

    def test_validity_fails_even_with_full_coverage(self) -> None:
        # 새 측정의 40%가 범위 밖 → 유효성 0.6 < 0.8 → LOW (커버리지는 나머지로 충분해도)
        base = synth_samples([(100, 3.0, 150)])
        samples = tuple(Sample(s.t_s, s.dist_m, 250) if int(s.t_s) % 5 in (1, 3) else s for s in base)
        _, quality = clean_hr(samples, cfg)
        self.assertEqual(quality, Quality.LOW)

    def test_coverage_uses_active_axis_when_available(self) -> None:
        # 벽시계로 60초 일시정지(샘플 없음)가 있어도 활동 시간축에서는 이어져 있어 커버리지를 깎지 않는다
        a = [Sample(t, 3.0 * t, 150, t_active_s=t) for t in range(0, 60)]
        b = [Sample(t, 3.0 * (t - 60) + 177, 150, t_active_s=t - 60) for t in range(120, 180)]
        self.assertAlmostEqual(hr_coverage(tuple(a + b), cfg), 1.0)
        wall = tuple(Sample(s.t_s, s.dist_m, s.hr) for s in a + b)  # t_active_s 없음 → 벽시계축 → 59~120 공백 중 69~110 = 41초 미커버
        self.assertAlmostEqual(hr_coverage(wall, cfg), (179 - 41) / 179, delta=1e-9)

    def test_no_hr(self) -> None:
        _, quality = clean_hr(synth_samples([(60, 3.0, None)]), cfg)
        self.assertEqual(quality, Quality.NONE)


class CleanGpsTest(unittest.TestCase):
    def test_speed_spike_removed_and_flagged(self) -> None:
        samples = list(synth_samples([(100, 3.0, None)]))
        # 50초 지점에 50m 점프(50 m/s) 삽입
        samples = [s if s.t_s < 50 else Sample(s.t_s, s.dist_m + 50.0, s.hr) for s in samples]
        cleaned, pauses, quality = clean_gps(samples, (), cfg)
        self.assertEqual(quality, Quality.LOW)  # 53/350 = 15% 제거
        self.assertAlmostEqual(cleaned[-1].dist_m, 297.0, delta=1e-6)  # 스파이크 증분(53m) 전체를 버림
        self.assertEqual(pauses, ())

    def test_stillness_becomes_pause(self) -> None:
        samples = synth_samples([(60, 3.0, None), (20, 0.0, None), (60, 3.0, None)])
        cleaned, pauses, quality = clean_gps(samples, (), cfg)
        self.assertEqual(quality, Quality.OK)
        self.assertEqual(len(pauses), 1)
        self.assertAlmostEqual(pauses[0].start_s, 60.0)
        self.assertAlmostEqual(pauses[0].end_s, 80.0)
        self.assertAlmostEqual(moving_seconds(140, pauses), 120.0)

    def test_manual_distance_skips_filter(self) -> None:
        samples = synth_samples([(60, 3.0, None)])
        _, _, quality = clean_gps(samples, (), cfg, distance_source="manual")
        self.assertEqual(quality, Quality.MANUAL)


    def test_dist_stale_samples_are_interpolated_not_judged(self) -> None:
        # 3 m/s 1Hz 위치 스트림 사이에 거리 복사본(dist_stale) 샘플 40개를 끼운다:
        # 정지·제거 판정에 들어가지 않고 위치 샘플 사이 보간으로 채워져 하류 값이 위치 샘플만 있을 때와 같다.
        base = tuple(synth_samples([(60, 3.0, None)]))
        stale = [Sample(t_s=s.t_s + 0.3, dist_m=s.dist_m, hr=150, dist_stale=True) for s in base[10:50]]
        samples = tuple(sorted(base + tuple(stale), key=lambda s: s.t_s))
        cleaned, pauses, quality = clean_gps(samples, (), cfg)
        self.assertEqual(quality, Quality.OK)
        self.assertEqual(pauses, ())
        self.assertEqual(len(cleaned), len(samples))
        pos_only, _, _ = clean_gps(base, (), cfg)
        st = [s for s in cleaned if s.dist_stale]
        self.assertEqual(len(st), 40)
        for s in st:
            self.assertAlmostEqual(s.dist_m, dist_at(pos_only, s.t_s), delta=1e-6)  # 직선 위 보간
            self.assertAlmostEqual(s.speed_mps, 3.0, delta=1e-9)
            self.assertEqual(s.hr, 150)
        self.assertAlmostEqual(walking_seconds(cleaned, (), cfg), 0.0)
        self.assertAlmostEqual(dist_at(cleaned, 30.5), dist_at(pos_only, 30.5), delta=1e-6)
        self.assertEqual(len(make_splits(cleaned, (), cfg)), len(make_splits(pos_only, (), cfg)))


class SplitTest(unittest.TestCase):
    def test_incomplete_last_split_dropped(self) -> None:
        samples = synth_samples([(150, 3.0, 150)])
        splits = make_splits(samples, (), cfg)
        self.assertEqual(len(splits), 2)
        self.assertAlmostEqual(splits[0].distance_m, 180.0, delta=1e-6)
        self.assertAlmostEqual(splits[0].pace_sec_km, 1000 / 3.0, delta=1e-6)
        self.assertAlmostEqual(splits[0].avg_hr, 150.0)
        self.assertAlmostEqual(splits[0].pace_cv, 0.0)

    def test_pause_marks_split_on_active_axis(self) -> None:
        # 벽시계 180초, 일시정지 10초 → 활동 시간 170초 → 완전한 스플릿 2개. 정지 시점(활동 70초)은 2번째 스플릿
        samples = synth_samples([(180, 3.0, 150)])
        splits = make_splits(samples, (Pause(70, 80),), cfg)
        self.assertEqual([s.has_pause for s in splits], [False, True])
        self.assertEqual(splits[1].start_s, 60.0)

    def test_dist_at_and_wall_time(self) -> None:
        samples = synth_samples([(10, 2.0, None)])
        self.assertAlmostEqual(dist_at(samples, 5.5), 11.0)
        self.assertAlmostEqual(dist_at(samples, 99), 20.0)
        pauses = (Pause(100, 130),)
        self.assertAlmostEqual(wall_time_for_moving(90, pauses), 90)
        self.assertAlmostEqual(wall_time_for_moving(120, pauses), 150)

    def test_normalize_active_axis_and_speed(self) -> None:
        samples = synth_samples([(30, 3.0, None)])
        norm = normalize_samples(samples, (Pause(10, 15),))
        self.assertAlmostEqual(norm[9].t_active_s, 9.0)
        self.assertAlmostEqual(norm[15].t_active_s, 10.0)   # 정지 5초 동안 활동 시간은 멈춤
        self.assertAlmostEqual(norm[-1].t_active_s, 25.0)
        self.assertTrue(all(abs(s.speed_mps - 3.0) < 1e-9 for s in norm[:9]))
        self.assertAlmostEqual(dist_at_active(norm, 20.0), 75.0, delta=1e-6)  # 활동 20초 = 벽시계 25초 → 75m (합성 거리는 정지 중에도 증가)

    def test_walking_seconds(self) -> None:
        samples = synth_samples([(60, 2.5, None), (30, 1.0, None), (60, 2.5, None)])
        self.assertAlmostEqual(walk_speed_threshold(samples, (), cfg), 0.7 * 2.5)  # 중앙 2.5 → 1.75 (하한 1.5 초과)
        self.assertAlmostEqual(walking_seconds(samples, (), cfg), 30.0)
        self.assertAlmostEqual(walking_seconds(samples, (Pause(60, 90),), cfg), 0.0)

    def test_slow_steady_jog_is_not_walking(self) -> None:
        # 8:30/km(1.96 m/s) 로 20분: 절대 2.0 m/s 규칙이면 전부 걷기지만, 자기 중앙 속도 기준이면 걷기 0
        samples = synth_samples([(1200, 1.96, None)])
        self.assertAlmostEqual(walk_speed_threshold(samples, (), cfg), max(1.5, 0.7 * 1.96))
        self.assertAlmostEqual(walking_seconds(samples, (), cfg), 0.0)

    def test_all_walk_is_caught_by_floor(self) -> None:
        # 20분 내내 1.4 m/s 걷기: 중앙×0.7 = 0.98 이지만 하한 1.5 가 적용되어 전부 걷기 (안전 게이트)
        samples = synth_samples([(1200, 1.4, None)])
        self.assertAlmostEqual(walk_speed_threshold(samples, (), cfg), cfg.WALK_SPEED_FLOOR_MPS)
        self.assertAlmostEqual(walking_seconds(samples, (), cfg), 1200.0)

    def test_threshold_is_time_weighted(self) -> None:
        # 3 m/s 구간을 0.25초 간격(밀도 4배)으로, 1.4 m/s 구간을 1초 간격으로 같은 시간(60초씩) → 시간 가중 중앙은 두 값 사이,
        # 샘플 수 가중이었다면 3 m/s 쪽으로 치우친다. 여기서는 어느 쪽이든 임계가 1.4 초과여서 걷기 60초.
        fast = [Sample(i * 0.25, 3.0 * i * 0.25) for i in range(241)]          # 0~60초
        slow = [Sample(60.0 + k, 180.0 + 1.4 * k) for k in range(1, 61)]      # 60~120초
        samples = tuple(fast + slow)
        thr = walk_speed_threshold(samples, (), cfg)
        self.assertGreater(thr, 1.4)
        self.assertAlmostEqual(walking_seconds(samples, (), cfg), 60.0)


class ChartSeriesTest(unittest.TestCase):
    def test_points_every_step_until_the_last_full_step(self) -> None:
        points = make_chart_series(synth_samples([(62, 3.0, 150)]), (), cfg)
        self.assertEqual([p.t_active_s for p in points], [5.0 * i for i in range(1, 13)])
        # 양끝 점은 구간이 러닝 안으로 잘려도 같은 속도면 같은 페이스다
        for p in points:
            self.assertAlmostEqual(p.pace_sec_km, 1000 / 3.0, delta=1e-6)
            self.assertAlmostEqual(p.avg_hr, 150.0)

    def test_pace_uses_the_surrounding_window(self) -> None:
        points = {p.t_active_s: p for p in make_chart_series(synth_samples([(60, 2.0, None), (60, 4.0, None)]), (), cfg)}
        self.assertAlmostEqual(points[50.0].pace_sec_km, 20 / 0.040, delta=1e-6)   # 40~60초: 2 m/s
        self.assertAlmostEqual(points[60.0].pace_sec_km, 20 / 0.060, delta=1e-6)   # 50~70초: 반반
        self.assertAlmostEqual(points[70.0].pace_sec_km, 20 / 0.080, delta=1e-6)   # 60~80초: 4 m/s

    def test_heart_rate_is_the_previous_step_mean_of_fresh_samples(self) -> None:
        samples = tuple(Sample(float(t), 3.0 * t, hr=150 if t < 3 else 170, hr_stale=t >= 3) for t in range(11))
        points = make_chart_series(samples, (), cfg)
        self.assertEqual([p.avg_hr for p in points], [150.0, None])   # [0,5): 0~2초만 새 측정, [5,10): 전부 복사본

    def test_pause_does_not_cut_the_window(self) -> None:
        # 벽시계 20~30초 정지 → 활동 50초. 활동 20초 점의 구간(10~30초)은 정지 전후 10초씩이고 같은 속도다
        samples = synth_samples([(20, 3.0, None), (10, 0.0, None), (30, 3.0, None)])
        points = make_chart_series(samples, (Pause(20, 30),), cfg)
        self.assertEqual(len(points), 10)
        self.assertAlmostEqual(points[3].t_active_s, 20.0)
        self.assertAlmostEqual(points[3].pace_sec_km, 1000 / 3.0, delta=1e-6)

    def test_too_short_runs_have_no_points(self) -> None:
        self.assertEqual(make_chart_series(synth_samples([(4, 3.0, None)]), (), cfg), ())
        self.assertEqual(make_chart_series((Sample(0.0, 0.0),), (), cfg), ())


class PeakHrTest(unittest.TestCase):
    def test_short_spike_ignored_plateau_counted(self) -> None:
        samples = list(synth_samples([(60, 3.0, 150), (12, 3.0, 180), (60, 3.0, 150)]))
        self.assertEqual(sustained_peak_hr(samples, cfg), 180)
        spike = list(synth_samples([(60, 3.0, 150), (3, 3.0, 165), (60, 3.0, 150)]))
        self.assertEqual(sustained_peak_hr(spike, cfg), 150)
        self.assertIsNone(sustained_peak_hr(synth_samples([(60, 3.0, None)]), cfg))


class SteadyTest(unittest.TestCase):
    def test_filters(self) -> None:
        samples = synth_samples([(720, 3.0, 150)])  # 12분, HR 150/188 = 0.80
        splits = make_splits(samples, (), cfg)
        steady = steady_splits(splits, 188, cfg)
        self.assertEqual([s.index for s in steady], [5, 6, 7, 8, 9, 10, 11])
        # 10초 정지 → 활동 710초 → 스플릿 11개(0~10), 정지가 든 스플릿(활동 400초 → 6번) 제외 → 5, 7, 8, 9, 10
        with_pause = make_splits(samples, (Pause(400, 410),), cfg)
        self.assertEqual(len(with_pause), 11)
        self.assertEqual([s.index for s in steady_splits(with_pause, 188, cfg)], [5, 7, 8, 9, 10])
        self.assertEqual(steady_splits(splits, None, cfg), ())
        too_hard = make_splits(synth_samples([(720, 3.0, 178)]), (), cfg)  # 0.947
        self.assertEqual(steady_splits(too_hard, 188, cfg), ())

    def test_drift_filter(self) -> None:
        def split(i: int, pace: float, hr: float) -> Split:
            return Split(i, i * 60.0, (i + 1) * 60.0, 60000 / pace, pace, hr, False, 0.0)
        splits = [split(i, 300.0, 150.0) for i in range(4)] + [split(i, 300.0, 165.0) for i in range(4, 8)]
        kept, decoupled = drift_filter(splits, cfg)
        self.assertTrue(decoupled)
        self.assertEqual(len(kept), 4)
        flat = [split(i, 300.0, 150.0) for i in range(8)]
        kept, decoupled = drift_filter(flat, cfg)
        self.assertFalse(decoupled)
        self.assertEqual(len(kept), 8)
        short = splits[:3]
        self.assertEqual(drift_filter(short, cfg), (tuple(short), False))


if __name__ == "__main__":
    unittest.main()


class KmSplitTest(unittest.TestCase):
    """거리 스플릿 — 랭킹 PACE 후보 (ranking-contract §4, analysis-contract §19)."""

    @staticmethod
    def _pts(pairs: list[tuple[float, float]]) -> tuple[Sample, ...]:
        """(활동초, 누적 m) → 샘플."""
        return tuple(Sample(t_s=t, dist_m=d, t_active_s=t) for t, d in pairs)

    def test_uniform_run_every_split_equal(self) -> None:
        splits = km_splits(self._pts([(0, 0), (900, 3000)]), cfg)
        self.assertEqual([s.index for s in splits], [1, 2, 3])
        for s in splits:
            self.assertAlmostEqual(s.pace_sec_km, 300.0)

    def test_below_one_km_has_no_candidate(self) -> None:
        self.assertEqual(km_splits(self._pts([(0, 0), (200, 900)]), cfg), ())
        self.assertIsNone(best_km_split(()))

    def test_partial_tail_is_not_a_candidate(self) -> None:
        """1.4km 러닝의 후보는 0~1km 하나뿐. 남은 400m는 스플릿이 되지 않는다."""
        splits = km_splits(self._pts([(0, 0), (300, 1000), (420, 1400)]), cfg)
        self.assertEqual(len(splits), 1)
        self.assertEqual(splits[0].index, 1)

    def test_boundary_is_interpolated_not_snapped_to_sample(self) -> None:
        """샘플이 1000m에 걸치지 않아도 경계는 보간으로 잡는다."""
        splits = km_splits(self._pts([(0, 0), (200, 800), (300, 1300)]), cfg)
        self.assertAlmostEqual(splits[0].end_active_s, 240.0)  # 800m→1300m 구간의 1000m 지점
        self.assertAlmostEqual(splits[0].pace_sec_km, 240.0)

    def test_fastest_split_wins_and_ties_take_the_earlier_one(self) -> None:
        """같은 페이스가 여러 번 나오면 먼저 끝난 스플릿을 쓴다."""
        splits = (
            KmSplit(1, 0.0, 300.0, 1000.0),
            KmSplit(2, 300.0, 580.0, 1000.0),
            KmSplit(3, 580.0, 860.0, 1000.0),
        )
        best = best_km_split(splits)
        self.assertEqual(best.index, 2)

    def test_tie_survives_float_noise(self) -> None:
        """정수 초로 동률이면 소수점 잡음이 있어도 먼저 끝난 쪽을 고른다."""
        splits = (
            KmSplit(1, 0.0, 280.4, 1000.0),
            KmSplit(2, 280.4, 560.6, 1000.0),  # 0.2초 빠르지만 정수로는 같은 280초
        )
        self.assertEqual(half_up(splits[0].pace_sec_km), half_up(splits[1].pace_sec_km))
        self.assertEqual(best_km_split(splits).index, 1)

    def test_half_up_differs_from_bankers_rounding(self) -> None:
        self.assertEqual(half_up(336.5), 337)
        self.assertEqual(round(336.5), 336)  # 계약이 요구하는 값이 아니다

    def test_distance_gained_while_paused_is_not_credited(self) -> None:
        """일시정지 중 늘어난 거리는 스플릿을 빠르게 만들지 않는다."""
        raw = (Sample(t_s=0.0, dist_m=0.0), Sample(t_s=100.0, dist_m=300.0),
               Sample(t_s=160.0, dist_m=600.0), Sample(t_s=460.0, dist_m=1600.0))
        pauses = (Pause(100.0, 160.0, "user"),)
        samples = normalize_samples(raw, pauses)
        with_pause_distance = km_splits(samples, cfg)[0]
        without = km_splits(ranking_curve(samples, pauses), cfg)[0]
        self.assertAlmostEqual(with_pause_distance.pace_sec_km, 220.0)  # 정지 중 300m를 공짜로 먹은 값
        self.assertAlmostEqual(without.pace_sec_km, 310.0)

    def test_splits_are_contiguous_across_a_plateau(self) -> None:
        """제자리 구간이 있어도 split k의 시작은 split k-1의 끝과 같아야 한다."""
        pts = self._pts([(0, 0), (300, 1000), (330, 1000), (660, 2000)])
        self.assertAlmostEqual(time_at_distance(pts, 1000.0), 300.0)
        first, second = km_splits(pts, cfg)
        self.assertAlmostEqual(first.end_active_s, second.start_active_s)
        self.assertAlmostEqual(first.pace_sec_km, 300.0)
        self.assertAlmostEqual(second.pace_sec_km, 360.0)  # 제자리 30초는 다음 스플릿에
