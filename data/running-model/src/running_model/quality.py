"""§2.3 심박/GPS 품질 필터, 활동 시간축 정규화, 1분 스플릿, §7.3 steady 세그먼트, 드리프트 필터. 전부 순수 함수.

두 시간축: ``t_s``(벽시계, 세션 시작 기준)와 ``t_active_s``(일시정지 제외). 스플릿·정렬은 활동 시간축(§2.3 v0.2).
"""

from __future__ import annotations

import math
import statistics
from bisect import bisect_left, bisect_right
from dataclasses import replace
from typing import Iterable, Sequence

from .config import DEFAULT_CONFIG, Config
from .schemas import ChartPoint, KmSplit, Pause, Quality, Sample, Split


# ---------------------------------------------------------------- 심박 필터

def hr_coverage(samples: Sequence[Sample], cfg: Config = DEFAULT_CONFIG) -> float:
    """유효 심박 측정(hr 있음, stale 아님)에서 ``HR_COVERAGE_WINDOW_S`` 이내인 시간의 비율 (0~1).

    시간축은 모든 샘플에 ``t_active_s``가 있으면 활동 시간, 아니면 벽시계 ``t_s``다. 활동 시간축이면 일시정지는
    분모에서 빠지고 정지 전후 샘플이 이어져 있어 일시정지가 커버리지를 깎지 않는다. 샘플 2개 미만이면 0. [H, 스펙 외]"""
    samples = tuple(samples)
    if len(samples) < 2:
        return 0.0
    use_active = all(s.t_active_s is not None for s in samples)
    key = (lambda s: s.t_active_s) if use_active else (lambda s: s.t_s)
    t0, t1 = key(samples[0]), key(samples[-1])
    span = t1 - t0
    if span <= 0:
        return 0.0
    w = cfg.HR_COVERAGE_WINDOW_S
    covered = 0.0
    cur_start: float | None = None
    cur_end: float | None = None
    for s in samples:
        if s.hr is None or s.hr_stale:
            continue
        a, b = max(t0, key(s) - w), min(t1, key(s) + w)
        if cur_end is None or a > cur_end:
            if cur_end is not None:
                covered += cur_end - cur_start
            cur_start, cur_end = a, b
        else:
            cur_end = max(cur_end, b)
    if cur_end is not None:
        covered += cur_end - cur_start
    return covered / span


def clean_hr(samples: Sequence[Sample], cfg: Config = DEFAULT_CONFIG) -> tuple[tuple[Sample, ...], Quality]:
    """범위 밖(40<hr<220) 제거, 초당 15bpm 초과 점프 제거, stale 샘플 제외. 심박 전무 → NONE. [H]

    품질 = 유효성(유효 측정 / 새 측정 ≥ ``HR_VALID_RATIO_MIN``) AND 커버리지(``hr_coverage`` ≥ ``HR_COVERAGE_MIN``).
    분모를 전체 샘플로 두지 않는 이유: 실기기는 심박 갱신(~3초)보다 메시지(초당 3~4개)가 훨씬 잦아 샘플 수 대비 비율은
    센서가 아니라 케이던스를 재게 된다. null·공백은 시간 커버리지가 담당한다. 어댑터(§2.5)와 같은 정의 [H, 스펙 외]."""
    samples = tuple(samples)
    if not samples or all(s.hr is None for s in samples):
        return samples, Quality.NONE
    out: list[Sample] = []
    prev_t: float | None = None
    prev_hr: int | None = None
    valid = considered = 0
    for s in samples:
        hr = s.hr
        if hr is not None:
            if s.hr_stale:
                hr = None
            else:
                considered += 1  # 새 측정(유효 여부와 무관)
                if not (cfg.HR_MIN < hr < cfg.HR_MAX):
                    hr = None
                elif prev_hr is not None:
                    dt = s.t_s - (prev_t or 0.0)
                    if dt > 0 and abs(hr - prev_hr) / dt > cfg.HR_JUMP_MAX_BPM_S:
                        hr = None
            if hr is not None:
                prev_t, prev_hr = s.t_s, hr
                valid += 1
        out.append(s if hr == s.hr else replace(s, hr=hr))
    cleaned = tuple(out)
    validity = valid / considered if considered else 0.0
    ok = validity >= cfg.HR_VALID_RATIO_MIN and hr_coverage(cleaned, cfg) >= cfg.HR_COVERAGE_MIN
    return cleaned, (Quality.OK if ok else Quality.LOW)


# ---------------------------------------------------------------- GPS 필터

def merge_pauses(pauses: Iterable[Pause]) -> tuple[Pause, ...]:
    ordered = sorted((p for p in pauses if p.end_s > p.start_s), key=lambda p: p.start_s)
    merged: list[Pause] = []
    for p in ordered:
        if merged and p.start_s <= merged[-1].end_s:
            last = merged[-1]
            merged[-1] = Pause(last.start_s, max(last.end_s, p.end_s), "user" if "user" in (last.type, p.type) else last.type)
        else:
            merged.append(p)
    return tuple(merged)


def clean_gps(samples: Sequence[Sample], pauses: Iterable[Pause], cfg: Config = DEFAULT_CONFIG,
              distance_source: str = "gps") -> tuple[tuple[Sample, ...], tuple[Pause, ...], Quality]:
    """순간 속도 > 8 m/s 증분 제거(누적 거리 재구성), 10초 이상 정지는 auto pause로 추가.
    제거 거리 비율 ≥ 5% → LOW. 수동 거리(트레드밀)는 필터 없이 MANUAL. [H]

    ``dist_stale`` 샘플(거리 객체가 직전 복사본, 예: 심박 전용 메시지)은 위치 관측이 아니므로 속도·정지·제거 판정에서
    제외하고, 정제된 위치 샘플 사이를 선형 보간해 ``dist_m``·``speed_mps``를 채운다. 직선 위의 점을 다시 직선 보간하는
    것이라 하류(스플릿·걷기·12분 거리)의 값은 위치 샘플만 있을 때와 같다 [H, 스펙 외]."""
    samples = tuple(samples)
    merged = merge_pauses(pauses)
    if distance_source == "manual":
        return samples, merged, Quality.MANUAL
    pos_idx = [i for i, s in enumerate(samples) if not s.dist_stale]
    if len(pos_idx) < 2:
        pos_idx = list(range(len(samples)))  # 위치 관측이 부족하면 전부 위치로 취급
    if len(pos_idx) < 2:
        return samples, merged, Quality.NONE

    kept: dict[int, Sample] = {pos_idx[0]: samples[pos_idx[0]]}
    cum = samples[pos_idx[0]].dist_m
    removed = 0.0
    still_start: float | None = None
    auto: list[Pause] = []
    for prev_i, cur_i in zip(pos_idx, pos_idx[1:]):
        prev, cur = samples[prev_i], samples[cur_i]
        dt = cur.t_s - prev.t_s
        if dt <= 0:
            continue  # 중복/역행 타임스탬프는 버린다
        dd = cur.dist_m - prev.dist_m
        speed = dd / dt
        if speed > cfg.GPS_SPEED_MAX_MPS:
            removed += dd
            dd = 0.0
        elif dd < 0:
            dd = 0.0  # 누적 거리 역행은 무시 (제거 비율에는 넣지 않음)
        cum += dd
        kept[cur_i] = replace(cur, dist_m=cum)
        if 0.0 <= speed < cfg.GPS_STILL_SPEED_MPS and pause_overlap(merged, prev.t_s, cur.t_s) == 0:
            if still_start is None:
                still_start = prev.t_s
        else:
            if still_start is not None and prev.t_s - still_start >= cfg.GPS_STILL_S:
                auto.append(Pause(still_start, prev.t_s, "auto"))
            still_start = None
    last_pos = samples[pos_idx[-1]]
    if still_start is not None and last_pos.t_s - still_start >= cfg.GPS_STILL_S:
        auto.append(Pause(still_start, last_pos.t_s, "auto"))

    raw_total = last_pos.dist_m - samples[pos_idx[0]].dist_m
    ratio = removed / raw_total if raw_total > 0 else 0.0
    quality = Quality.LOW if ratio >= cfg.GPS_REMOVED_RATIO_MAX else Quality.OK
    all_pauses = merge_pauses(merged + tuple(auto))

    position = tuple(kept[i] for i in pos_idx if i in kept)
    if len(pos_idx) == len(samples):
        return position, all_pauses, quality

    out: list[Sample] = []
    for i, s in enumerate(samples):
        if not s.dist_stale:
            if i in kept:
                out.append(kept[i])
            continue
        out.append(replace(s, dist_m=dist_at(position, s.t_s), speed_mps=_segment_speed(position, s.t_s)))
    return tuple(out), all_pauses, quality


def _segment_speed(position: Sequence[Sample], t_s: float) -> float | None:
    """t_s 를 감싸는 위치 샘플 구간의 평균 속도. 양끝 밖이면 가장 가까운 구간, 구간이 없으면 None."""
    if len(position) < 2:
        return None
    i = bisect_right(position, t_s, key=lambda s: s.t_s)
    i = min(max(i, 1), len(position) - 1)
    a, b = position[i - 1], position[i]
    span = b.t_s - a.t_s
    return (b.dist_m - a.dist_m) / span if span > 0 else None


# ---------------------------------------------------------------- 시간축 헬퍼

def paused_seconds_before(t_s: float, pauses: Iterable[Pause]) -> float:
    return sum(max(0.0, min(p.end_s, t_s) - p.start_s) for p in pauses if p.start_s < t_s)


def moving_seconds(duration_s: float, pauses: Iterable[Pause]) -> float:
    return duration_s - paused_seconds_before(duration_s, pauses)


def active_position(t_s: float, pauses: Iterable[Pause]) -> float:
    """벽시계 t_s → 활동 시간축."""
    return t_s - paused_seconds_before(t_s, pauses)


def wall_time_for_moving(moving_s: float, pauses: Iterable[Pause]) -> float:
    """활동 시간 → 벽시계 시간. pauses는 병합·정렬되어 있어야 한다."""
    wall = moving_s
    for p in sorted(pauses, key=lambda p: p.start_s):
        if p.start_s <= wall:
            wall += p.seconds
        else:
            break
    return wall


def pause_overlap(pauses: Iterable[Pause], start_s: float, end_s: float) -> float:
    return sum(max(0.0, min(p.end_s, end_s) - max(p.start_s, start_s)) for p in pauses)


def normalize_samples(samples: Sequence[Sample], pauses: Iterable[Pause]) -> tuple[Sample, ...]:
    """``t_active_s``를 t_s와 pauses에서 다시 계산하고, ``speed_mps``가 없으면 인접 샘플 차분으로 채운다.
    어댑터가 넣은 t_active_s가 있어도 GPS 필터가 pause를 추가할 수 있어 항상 재계산한다."""
    pauses = tuple(pauses)
    out: list[Sample] = []
    for i, s in enumerate(samples):
        ta = active_position(s.t_s, pauses)
        speed = s.speed_mps
        if speed is None:
            if i + 1 < len(samples):
                nxt = samples[i + 1]
                dt = active_position(nxt.t_s, pauses) - ta
                speed = (nxt.dist_m - s.dist_m) / dt if dt > 0 else None
            elif out:
                speed = out[-1].speed_mps
        out.append(replace(s, t_active_s=ta, speed_mps=speed))
    return tuple(out)


def _interp(samples: Sequence[Sample], t: float, key) -> float:
    if not samples:
        return 0.0
    if t <= key(samples[0]):
        return samples[0].dist_m
    if t >= key(samples[-1]):
        return samples[-1].dist_m
    i = bisect_right(samples, t, key=key)
    a, b = samples[i - 1], samples[i]
    span = key(b) - key(a)
    if span <= 0:
        return a.dist_m
    return a.dist_m + (t - key(a)) / span * (b.dist_m - a.dist_m)


def dist_at(samples: Sequence[Sample], t_s: float) -> float:
    """벽시계 t_s에서의 누적 거리(선형 보간). 범위 밖은 양끝값."""
    return _interp(samples, t_s, lambda s: s.t_s)


def dist_at_active(samples: Sequence[Sample], t_active_s: float) -> float:
    """활동 시간 t_active_s에서의 누적 거리(선형 보간). ``normalize_samples`` 이후에만 쓴다."""
    return _interp(samples, t_active_s, lambda s: s.t_active_s if s.t_active_s is not None else s.t_s)


def window_distance(samples: Sequence[Sample], start_s: float, end_s: float) -> float:
    return dist_at(samples, end_s) - dist_at(samples, start_s)


def window_distance_active(samples: Sequence[Sample], start_s: float, end_s: float) -> float:
    return dist_at_active(samples, end_s) - dist_at_active(samples, start_s)


def hr_values(samples: Iterable[Sample], start_s: float = 0.0, end_s: float = math.inf) -> list[int]:
    return [s.hr for s in samples if s.hr is not None and not s.hr_stale and start_s <= s.t_s < end_s]


def mean_hr(samples: Iterable[Sample], start_s: float = 0.0, end_s: float = math.inf) -> float | None:
    values = hr_values(samples, start_s, end_s)
    return statistics.fmean(values) if values else None


def _moving_steps(samples: Sequence[Sample], pauses: tuple[Pause, ...]) -> list[tuple[float, float]]:
    """일시정지 밖 인접 샘플 쌍의 (속도, dt)."""
    steps: list[tuple[float, float]] = []
    for prev, cur in zip(samples, samples[1:]):
        dt = cur.t_s - prev.t_s
        if dt <= 0 or pause_overlap(pauses, prev.t_s, cur.t_s) > 0:
            continue
        steps.append(((cur.dist_m - prev.dist_m) / dt, dt))
    return steps


def walk_speed_threshold(samples: Sequence[Sample], pauses: Iterable[Pause], cfg: Config = DEFAULT_CONFIG) -> float:
    """걷기 임계 = max(WALK_SPEED_FLOOR_MPS, WALK_SPEED_RATIO × 시간 가중 중앙 속도). 샘플이 없으면 하한. [H, 스펙 외]

    러닝 자신을 기준으로 잡아야 느린 러너의 편한 페이스가 걷기로 읽히지 않고, 하한이 있어야 내내 걸은 사람이
    "연속 달리기 성공"으로 최대 노력 테스트에 보내지지 않는다. 시간 가중 중앙값은 샘플 밀도(3~4Hz 구간 vs 공백)에 흔들리지 않는다."""
    steps = _moving_steps(samples, tuple(pauses))
    if not steps:
        return cfg.WALK_SPEED_FLOOR_MPS
    steps.sort(key=lambda s: s[0])
    half = sum(dt for _, dt in steps) / 2.0
    acc = 0.0
    median = steps[-1][0]
    for speed, dt in steps:
        acc += dt
        if acc >= half:
            median = speed
            break
    return max(cfg.WALK_SPEED_FLOOR_MPS, cfg.WALK_SPEED_RATIO * median)


def walking_seconds(samples: Sequence[Sample], pauses: Iterable[Pause], cfg: Config = DEFAULT_CONFIG) -> float:
    """속도 < ``walk_speed_threshold`` 인 (일시정지 밖) 구간의 합. R1 연속 달리기 판정용 (§4.6-①). [H]"""
    pauses = tuple(pauses)
    threshold = walk_speed_threshold(samples, pauses, cfg)
    return sum(dt for speed, dt in _moving_steps(samples, pauses) if speed < threshold)


def sustained_peak_hr(samples: Sequence[Sample], cfg: Config = DEFAULT_CONFIG,
                      start_s: float = 0.0, end_s: float = math.inf) -> int | None:
    """HRMAX_SUSTAIN_S 이상 지속된 최고 심박: 길이 ≥ 10s인 창의 최솟값 중 최댓값. [H]"""
    valid = [(s.t_s, s.hr) for s in samples if s.hr is not None and not s.hr_stale and start_s <= s.t_s <= end_s]
    best: int | None = None
    j = 0
    for i, (t0, _) in enumerate(valid):
        while j < len(valid) and valid[j][0] < t0 + cfg.HRMAX_SUSTAIN_S:
            j += 1
        if j >= len(valid):
            break
        window_min = min(h for _, h in valid[i:j + 1])
        if best is None or window_min > best:
            best = window_min
    return best


# ---------------------------------------------------------------- 스플릿 (활동 시간축)

def window_speed_cv(samples: Sequence[Sample], start_s: float, end_s: float,
                    cfg: Config = DEFAULT_CONFIG) -> float | None:
    """활동 시간 구간 내 PACE_CV_WINDOW_S 부분창 속도들의 변동계수(표준편차/평균)."""
    w = cfg.PACE_CV_WINDOW_S
    speeds: list[float] = []
    t = start_s
    while t + w <= end_s + 1e-9:
        speeds.append(window_distance_active(samples, t, t + w) / w)
        t += w
    if len(speeds) < 2:
        return None
    m = statistics.fmean(speeds)
    if m <= 0:
        return None
    return statistics.pstdev(speeds) / m


def make_splits(samples: Sequence[Sample], pauses: Iterable[Pause], cfg: Config = DEFAULT_CONFIG) -> tuple[Split, ...]:
    """활동 시간축 1분 스플릿. 심박은 stale 아닌 유효 샘플 평균. 마지막 불완전 스플릿은 버린다 (§2.3)."""
    if len(samples) < 2:
        return ()
    pauses = tuple(pauses)
    if any(s.t_active_s is None for s in samples):
        samples = normalize_samples(samples, pauses)
    length = cfg.SPLIT_SEC
    last_active = samples[-1].t_active_s or 0.0
    n = int(last_active // length)
    pause_positions = [active_position(p.start_s, pauses) for p in pauses]
    splits: list[Split] = []
    for i in range(n):
        s0, s1 = i * length, (i + 1) * length
        d = window_distance_active(samples, s0, s1)
        hrs = [s.hr for s in samples if s.hr is not None and not s.hr_stale
               and s.t_active_s is not None and s0 <= s.t_active_s < s1]
        splits.append(Split(
            index=i, start_s=s0, end_s=s1, distance_m=d,
            pace_sec_km=length / (d / 1000.0) if d > 0 else None,
            avg_hr=statistics.fmean(hrs) if hrs else None,
            has_pause=any(s0 <= pp < s1 for pp in pause_positions),
            pace_cv=window_speed_cv(samples, s0, s1, cfg),
        ))
    return tuple(splits)


def make_chart_series(samples: Sequence[Sample], pauses: Iterable[Pause],
                      cfg: Config = DEFAULT_CONFIG) -> tuple[ChartPoint, ...]:
    """결과 그래프 전용 시계열. 활동 시간축 ``CHART_STEP_S`` 간격 점마다 페이스와 심박. [H, 스펙 외]

    1분 스플릿을 잘게 쪼개면 steady·드리프트 판정 기준이 바뀌므로 그래프 값은 따로 낸다. 판정에는 쓰지 않는다.
    페이스는 점 앞뒤 ``CHART_PACE_WINDOW_S`` 구간(러닝 양끝에서는 잘림)의 거리로 낸다. 5초 거리만 쓰면 1Hz GPS
    잡음으로 점마다 20~30%씩 튄다. 일시정지 경계에서는 자르지 않는다. 활동 시간축이 정지 시간을 이미 뺐고,
    자르면 경계 점의 구간이 짧아져 오히려 더 튄다. 심박은 1분 스플릿과 같은 규칙으로 직전 간격
    ``[t - step, t)``의 stale 아닌 유효 샘플 평균이다."""
    if len(samples) < 2:
        return ()
    pauses = tuple(pauses)
    if any(s.t_active_s is None for s in samples):
        samples = normalize_samples(samples, pauses)
    step, half = cfg.CHART_STEP_S, cfg.CHART_PACE_WINDOW_S / 2.0
    last_active = samples[-1].t_active_s or 0.0
    # 점마다 전체 샘플을 훑으면 3시간 러닝에서 수천만 번 돈다. 시각순 목록을 이분 탐색한다.
    hr_samples = [(s.t_active_s, s.hr) for s in samples
                  if s.hr is not None and not s.hr_stale and s.t_active_s is not None]
    hr_times = [t for t, _ in hr_samples]
    points: list[ChartPoint] = []
    for i in range(1, int(last_active // step) + 1):
        t = i * step
        a, b = max(0.0, t - half), min(last_active, t + half)
        d = window_distance_active(samples, a, b)
        hrs = [hr for _, hr in hr_samples[bisect_left(hr_times, t - step):bisect_left(hr_times, t)]]
        points.append(ChartPoint(
            t_active_s=t,
            pace_sec_km=(b - a) / (d / 1000.0) if d > 0 else None,
            avg_hr=statistics.fmean(hrs) if hrs else None,
        ))
    return tuple(points)


# ---------------------------------------------------------------- 거리 스플릿 (랭킹 후보)

def _active(s: Sample) -> float:
    return s.t_active_s if s.t_active_s is not None else s.t_s


def ranking_curve(samples: Sequence[Sample], pauses: Iterable[Pause]) -> tuple[Sample, ...]:
    """거리 스플릿용 누적 거리 곡선. 일시정지 중 늘어난 거리는 빼고 누적한다. [H, 스펙 외]

    활동 시간축은 일시정지를 0초로 접기 때문에, 정지 중 늘어난 DISTANCE_TOTAL을 그대로 두면
    시간 없이 거리만 생기는 구간이 만들어지고 그 스플릿이 실제보다 빨라진다.
    ``normalize_samples`` 이후에만 쓴다. 합계는 ``metrics.distance_m`` 이하일 수 있다."""
    pauses = tuple(pauses)
    out: list[Sample] = []
    cum = 0.0
    prev: Sample | None = None
    for s in samples:
        if prev is not None:
            gain = s.dist_m - prev.dist_m
            if gain > 0 and pause_overlap(pauses, prev.t_s, s.t_s) <= 0:
                cum += gain
        out.append(replace(s, dist_m=cum))
        prev = s
    return tuple(out)


def time_at_distance(samples: Sequence[Sample], target_m: float) -> float:
    """누적 거리 ``target_m``에 **처음** 도달하는 활동 시각(선형 보간). 범위 밖은 양끝값.

    거리 지점마다 경계 시각이 하나여야 스플릿이 연속된다(split k의 시작 = split k-1의 끝).
    제자리 구간에서 머문 시간은 그 지점을 시작으로 삼는 다음 스플릿에 들어간다."""
    if not samples:
        return 0.0
    if target_m <= samples[0].dist_m:
        return _active(samples[0])
    if target_m >= samples[-1].dist_m:
        return _active(samples[-1])
    i = bisect_left(samples, target_m, key=lambda s: s.dist_m)
    lo, hi = samples[i - 1], samples[i]
    span = hi.dist_m - lo.dist_m
    if span <= 0:
        return _active(hi)
    return _active(lo) + (target_m - lo.dist_m) / span * (_active(hi) - _active(lo))


def km_splits(samples: Sequence[Sample], cfg: Config = DEFAULT_CONFIG) -> tuple[KmSplit, ...]:
    """고정 거리 스플릿(0~1km, 1~2km, …). 경계는 거리 보간, 시간은 활동 시간축.

    마지막 잔여(PARTIAL)는 만들지 않는다 — 거리 총합에는 들어가지만 페이스 후보가 아니다
    (analysis-contract §19). ``ranking_curve`` 를 통과한 샘플을 넣어야 한다."""
    if len(samples) < 2:
        return ()
    unit = cfg.KM_SPLIT_M
    origin = samples[0].dist_m
    total = samples[-1].dist_m - origin
    return tuple(
        KmSplit(
            index=k,
            start_active_s=time_at_distance(samples, origin + (k - 1) * unit),
            end_active_s=time_at_distance(samples, origin + k * unit),
            distance_m=unit,
        )
        for k in range(1, int(total // unit) + 1)
    )


def half_up(value: float) -> int:
    """양수 half-up 정수화 (ranking-contract §4). 페이스는 항상 양수다.

    ``round()``는 banker's rounding이라 336.5를 336으로 내린다. 계약이 요구하는 값이 아니다."""
    return int(value + 0.5)


def best_km_split(splits: Sequence[KmSplit]) -> KmSplit | None:
    """가장 빠른 거리 스플릿. 동률이면 먼저 끝난 것 (ranking-contract §4 "최초 유효 후보 시각").

    비교는 계약이 정한 정수 초/km로 한다. float 원값으로 비교하면 실제로는 동률인 스플릿이
    소수점 잡음으로 갈려 "최초" 규칙이 깨진다."""
    if not splits:
        return None
    return min(splits, key=lambda s: (half_up(s.pace_sec_km), s.end_active_s))


# ---------------------------------------------------------------- steady / 드리프트 (§7.3)

def steady_splits(splits: Iterable[Split], hrmax: int | None, cfg: Config = DEFAULT_CONFIG) -> tuple[Split, ...]:
    """시작 5분 이후, 일시정지 없음, 페이스 CV < 8%, 0.63 ≤ HR/HRmax ≤ 0.92."""
    if hrmax is None:
        return ()
    lo, hi = cfg.STEADY_HR_RANGE
    return tuple(
        s for s in splits
        if s.start_s >= cfg.STEADY_START_S
        and not s.has_pause
        and s.pace_sec_km is not None
        and s.pace_cv is not None and s.pace_cv < cfg.SPLIT_PACE_CV_MAX
        and s.avg_hr is not None and lo <= s.avg_hr / hrmax <= hi
    )


def drift_filter(splits: Sequence[Split], cfg: Config = DEFAULT_CONFIG) -> tuple[tuple[Split, ...], bool]:
    """후반부 (속도/심박) 효율이 전반부 대비 DECOUPLING_TH 이상 떨어지면 후반부 제외. [E14, B]
    반환 (남은 스플릿, 드리프트 발동 여부)."""
    splits = tuple(splits)
    if len(splits) < cfg.DECOUPLING_MIN_SPLITS:
        return splits, False
    half = len(splits) // 2

    def efficiency(part: Sequence[Split]) -> float:
        return statistics.fmean((s.speed_mps or 0.0) / (s.avg_hr or 1.0) for s in part)

    if efficiency(splits[half:]) < efficiency(splits[:half]) * (1.0 - cfg.DECOUPLING_TH):
        return splits[:half], True
    return splits, False
