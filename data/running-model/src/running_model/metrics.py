"""§7.7 거리·부하 지표. 로그(RunRecord 목록)와 기준일만으로 계산되는 순수 함수.

주(week) 경계: 월~일 (§12 미결 항목의 스펙 기본값). ``weekly_km_prev``는 직전 달력 주, ``weekly_km_cur``는
이번 달력 주(월요일~as_of)의 누적이다. ACWR은 계산하지 않는다 [E10b].
"""

from __future__ import annotations

import math
from collections import defaultdict
from datetime import date, timedelta
from typing import Iterable, Sequence

from .config import DEFAULT_CONFIG, Config
from .quality import clean_hr
from .schemas import Load, RunRecord, Sample


def runs_in_last_days(runs: Iterable[RunRecord], as_of: date, days: int) -> list[RunRecord]:
    """(as_of − days, as_of] 에 시작한 러닝."""
    lo = as_of - timedelta(days=days)
    return [r for r in runs if lo < r.started_date <= as_of]


def week_start(d: date) -> date:
    return d - timedelta(days=d.weekday())


def run_km(run: RunRecord) -> float:
    return run.distance_m / 1000.0


def longest_30d_km(runs: Iterable[RunRecord], as_of: date, cfg: Config = DEFAULT_CONFIG) -> float:
    """최근 30일 최장 거리(테스트 포함). [E10]"""
    recent = runs_in_last_days(runs, as_of, cfg.LONGEST_WINDOW_D)
    return max((run_km(r) for r in recent), default=0.0)


def weekly_km(runs: Iterable[RunRecord], as_of: date) -> tuple[float, float]:
    """(지난 주 누적 km, 이번 주 누적 km). 주 경계 월요일. [E11]"""
    cur_start = week_start(as_of)
    prev_start = cur_start - timedelta(days=7)
    prev = cur = 0.0
    for r in runs:
        d = r.started_date
        if cur_start <= d <= as_of:
            cur += run_km(r)
        elif prev_start <= d < cur_start:
            prev += run_km(r)
    return prev, cur


def comfortable_km(runs: Iterable[RunRecord], as_of: date, fallback: float,
                   cfg: Config = DEFAULT_CONFIG) -> float:
    """최근 30일 중 RPE ≤ 4로 완주한 최장 거리. 후보가 없으면 이전 값 유지. [H]"""
    recent = runs_in_last_days(runs, as_of, cfg.LONGEST_WINDOW_D)
    candidates = [run_km(r) for r in recent if r.rpe_cr10 is not None and r.rpe_cr10 <= cfg.COMFORTABLE_RPE_MAX]
    return max(candidates) if candidates else fallback


# ---------------------------------------------------------------- 부하

def srpe_load(run: RunRecord) -> float:
    """sRPE = RPE(CR10) × 활동 시간(분). ``duration_s``는 이미 일시정지를 뺀 값(§2.2). RPE 미입력이면 0. [E9, B]"""
    if run.rpe_cr10 is None:
        return 0.0
    return run.rpe_cr10 * run.duration_s / 60.0


def edwards_zone_minutes(samples: Sequence[Sample], hrmax: int, cfg: Config = DEFAULT_CONFIG) -> dict[int, float]:
    """Edwards 존(가중치 1..5)별 체류 분. 유효 심박 샘플 사이 dt를 앞 샘플의 존에 귀속."""
    minutes: dict[int, float] = defaultdict(float)
    valid = [s for s in samples if s.hr is not None]
    for prev, cur in zip(valid, valid[1:]):
        dt = cur.t_s - prev.t_s
        if dt <= 0:
            continue
        ratio = prev.hr / hrmax
        for lo, hi, w in cfg.EDWARDS_ZONES:
            if lo <= ratio < hi:
                minutes[w] += dt / 60.0
                break
    return dict(minutes)


def edwards_trimp(samples: Sequence[Sample], hrmax: int, cfg: Config = DEFAULT_CONFIG) -> float:
    """Σ 존별 분 × 가중치(1..5). [E8b, C]"""
    return sum(w * m for w, m in edwards_zone_minutes(samples, hrmax, cfg).items())


def derive_load(runs: Sequence[RunRecord], as_of: date, hrmax: int | None,
                cfg: Config = DEFAULT_CONFIG) -> Load:
    """7일 TRIMP/sRPE 합, sRPE 기반 ATL/CTL EWMA(τ=7/42일), 달력 주간 sRPE 변화율."""
    recent7 = runs_in_last_days(runs, as_of, cfg.LOAD_WINDOW_D)
    trimp = 0.0
    if hrmax:
        for r in recent7:
            cleaned, _ = clean_hr(r.samples, cfg)
            trimp += edwards_trimp(cleaned, hrmax, cfg)
    srpe7 = sum(srpe_load(r) for r in recent7)

    daily: dict[date, float] = defaultdict(float)
    for r in runs:
        if r.started_date <= as_of:
            daily[r.started_date] += srpe_load(r)
    atl = ctl = 0.0
    if daily:
        k_atl = 1.0 - math.exp(-1.0 / cfg.EWMA_TAU_ATL_D)
        k_ctl = 1.0 - math.exp(-1.0 / cfg.EWMA_TAU_CTL_D)
        day = min(daily)
        while day <= as_of:
            load = daily.get(day, 0.0)
            atl += (load - atl) * k_atl
            ctl += (load - ctl) * k_ctl
            day += timedelta(days=1)

    cur_start = week_start(as_of)
    prev_start = cur_start - timedelta(days=7)
    prev_load = sum(v for d, v in daily.items() if prev_start <= d < cur_start)
    cur_load = sum(v for d, v in daily.items() if cur_start <= d <= as_of)
    change = (cur_load - prev_load) / prev_load * 100.0 if prev_load > 0 else None
    return Load(trimp_edwards_7d=trimp, srpe_7d=srpe7, atl=atl, ctl=ctl, weekly_change_pct=change)
