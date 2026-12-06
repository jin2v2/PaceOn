"""모듈 C — 세션 빌더 (§6). ``build_session(available_min, zone, state) -> Prescription``. 순수 함수.

state에서 읽는 것: vdot, hrmax, longest_30d_km, weekly_km_prev, weekly_km_cur, confidence, user_id.

참조 구현(부록 A)과의 의도된 차이:
- ``time_unfilled:<분>``은 캡 적용까지 끝난 최종 남는 시간으로 계산한다(C12 문구). 참조 구현은 Z5에서
  캡 전에 계산해 §6.5 표의 (40,Z5) 2min / (60,Z5) 19min 은 실제 남는 시간(6.4분 / 26.5분)과 다르다.
- 캡 ④ 비례 축소는 본세트(E/M/T/I)만 줄이고 회복 조깅은 유지한다(참조 구현·§6.5 표와 동일. §6.3 문구의
  "jog" 포함은 표와 맞지 않아 표를 따름).
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime
from typing import Callable, Sequence

from .config import DEFAULT_CONFIG, Config
from .core.formulas import pace_sec_per_km, speed_for_vo2
from .core.zones import hr_target_for_pct
from .schemas import QUALITY_ZONES, Prescription, RunnerState, Segment, Zone
from .versioning import ALGO_VERSION, config_hash

MAIN_LABELS = ("E", "M", "T", "I")
INSUFFICIENT_TIME_FLAG = "insufficient_time_for_quality→built_as_Z2"
INSUFFICIENT_TIME_Z3_FLAG = "insufficient_time_for_Z3→built_as_Z2"


@dataclass
class _Seg:
    label: str
    minutes: float
    speed_mpm: float
    pct: float

    @property
    def dist_m(self) -> float:
        return self.minutes * self.speed_mpm


def _pick(total_min: float, table: Sequence[tuple[float, float]], default: float) -> float:
    """((≤분, 값), ...) 표에서 total_min에 맞는 값. 어느 구간에도 안 들면 default."""
    for limit, value in table:
        if total_min <= limit:
            return value
    return default


def e_pct(total_min: float, zone: Zone, cfg: Config = DEFAULT_CONFIG) -> float:
    """C2. E 페이스는 길수록 느리게. Z1은 Z2 − 0.06 (하한 0.59)."""
    p = _pick(total_min, cfg.E_PCT_BY_DURATION, cfg.E_PCT_LONG)
    if zone == Zone.Z1:
        p = max(cfg.Z1_FLOOR, p + cfg.Z1_OFFSET)
    return p


def i_volume_cap_km(weekly_km_prev: float, cfg: Config = DEFAULT_CONFIG) -> float:
    """C6. I 총거리 ≤ min(10km, 0.08 × 지난주 거리), 하한 2.0km."""
    return max(cfg.I_VOLUME_FLOOR_KM, min(cfg.I_VOLUME_CAP_KM, cfg.I_VOLUME_PCT_WEEKLY * weekly_km_prev))


def build_session(available_min: float, zone: Zone | str, state: RunnerState,
                  cfg: Config = DEFAULT_CONFIG, *, prescription_id: str | None = None,
                  created_at: datetime | None = None) -> Prescription:
    T = float(available_min)
    if T <= 0:
        raise ValueError("available_min must be positive")
    requested = Zone(zone)
    z = requested
    vdot, hrmax = state.vdot, state.hrmax
    flags: list[str] = []

    def spd(pct: float) -> float:
        return speed_for_vo2(pct * vdot, cfg)

    def seg(label: str, minutes: float, pct: float) -> _Seg:
        return _Seg(label, minutes, spd(pct), pct)

    # C1. 최소 시간
    if z in QUALITY_ZONES and T < cfg.QUALITY_MIN_TOTAL_MIN:
        flags.append(INSUFFICIENT_TIME_FLAG)
        z = Zone.Z2
    if z == Zone.Z3:
        wu = _pick(T, cfg.Z3_WU_BY_DURATION, cfg.Z3_WU_LONG)
        if T - wu - cfg.Z3_CD_MIN < cfg.Z3_MAIN_MIN_MIN:
            flags.append(INSUFFICIENT_TIME_Z3_FLAG)
            z = Zone.Z2

    segs: list[_Seg] = []
    if z in (Zone.Z1, Zone.Z2):
        segs = [seg("E", T, e_pct(T, z, cfg))]
    elif z == Zone.Z3:  # C3
        wu = _pick(T, cfg.Z3_WU_BY_DURATION, cfg.Z3_WU_LONG)
        cd = cfg.Z3_CD_MIN
        segs = [seg("WU", wu, cfg.WU_PCT), seg("M", T - wu - cd, cfg.M_PCT), seg("CD", cd, cfg.CD_PCT)]
    elif z == Zone.Z4:  # C4
        wu = _pick(T, cfg.Z4_WU_BY_DURATION, cfg.Z4_WU_LONG)
        work = min(T - wu - cfg.CD_MIN, _pick(T, cfg.T_WORK_BY_DURATION, cfg.T_WORK_LONG))
        cd = T - wu - work
        segs = [seg("WU", wu, cfg.WU_PCT)]
        if work <= cfg.T_CONT_MAX_MIN:
            segs.append(seg("T", work, cfg.T_PCT))
        else:  # 크루즈 인터벌
            reps, rest = cfg.T_CRUISE_REPS, cfg.T_CRUISE_REST_MIN
            per = (work - rest * (reps - 1)) / reps
            for i in range(reps):
                segs.append(seg("T", per, cfg.T_PCT))
                if i < reps - 1:
                    segs.append(seg("jog", rest, cfg.JOG_PCT))
        segs.append(seg("CD", cd, cfg.CD_PCT))
    elif z == Zone.Z5:  # C5, C6
        wu = _pick(T, cfg.Z5_WU_BY_DURATION, cfg.Z5_WU_LONG)
        cd = _pick(T, cfg.Z5_CD_BY_DURATION, cfg.Z5_CD_LONG)
        short = T <= cfg.I_SHORT_SESSION_MIN
        rep = cfg.I_REP_MIN_SHORT if short else cfg.I_REP_MIN
        rest = cfg.I_REST_MIN_SHORT if short else cfg.I_REST_MIN
        n = int((T - wu - cd + rest) // (rep + rest))
        i_speed = spd(cfg.I_PCT)
        n_cap = max(1, int((i_volume_cap_km(state.weekly_km_prev, cfg) * 1000.0) // (i_speed * rep)))
        if n_cap < n:
            flags.append(f"I_volume_capped:{n}->{n_cap}")
            n = n_cap
        n = max(1, n)
        segs = [seg("WU", wu, cfg.WU_PCT)]
        for i in range(n):
            segs.append(seg("I", rep, cfg.I_PCT))
            if i < n - 1:
                segs.append(seg("jog", rest, cfg.JOG_PCT))
        used = sum(s.minutes for s in segs)
        segs.append(seg("CD", max(0.0, min(T - used, cfg.CD_MAX)), cfg.CD_PCT))

    def total_m() -> float:
        return sum(s.dist_m for s in segs)

    # C7 / §6.3 거리 캡
    capped = False
    cap_km = state.longest_30d_km * cfg.SESSION_DIST_CAP_RATIO
    before_km = total_m() / 1000.0
    if cap_km > 0 and before_km > cap_km:
        capped = True
        flags.append(f"session_distance_capped:{before_km:.1f}->{cap_km:.1f}km")
        target_m = cap_km * 1000.0

        def over() -> float:
            return total_m() - target_m

        # ① CD → CD_MIN, ② WU → WU_MIN
        for label, floor in (("CD", cfg.CD_MIN), ("WU", cfg.WU_MIN)):
            for s in segs:
                if s.label == label and over() > 0 and s.minutes > floor:
                    cut_m = min((s.minutes - floor) * s.speed_mpm, over())
                    s.minutes -= cut_m / s.speed_mpm

        # ③ 반복 세션: 마지막 반복(+앞 조깅) 제거해도 여전히 ≥ cap일 때만 제거. 최소 1회 유지.
        def n_main() -> int:
            return sum(1 for s in segs if s.label in MAIN_LABELS)

        while over() > 0 and n_main() > 1 and any(s.label == "jog" for s in segs):
            idx = max(i for i, s in enumerate(segs) if s.label in MAIN_LABELS)
            rep_m = segs[idx].dist_m + (segs[idx - 1].dist_m if segs[idx - 1].label == "jog" else 0.0)
            if total_m() - rep_m < target_m:
                break
            del segs[idx]
            if segs[idx - 1].label == "jog":
                del segs[idx - 1]
            if "reps_reduced" not in flags:
                flags.append("reps_reduced")

        # ④ 남은 초과분은 본세트 시간을 비례 축소
        if over() > 0:
            main = [s for s in segs if s.label in MAIN_LABELS]
            main_m = sum(s.dist_m for s in main)
            if main_m > 0:
                ratio = max(0.0, (main_m - over()) / main_m)
                for s in main:
                    s.minutes *= ratio
        segs = [s for s in segs if s.minutes > cfg.MIN_SEGMENT_MIN]

        # ⑤ 연속 E 세션은 줄어든 총시간으로 E %VDOT를 다시 정하고 캡 거리에 맞춘다
        if z in (Zone.Z1, Zone.Z2):
            p = e_pct(sum(s.minutes for s in segs), z, cfg)
            segs = [_Seg("E", target_m / spd(p), spd(p), p)]

    total_min = sum(s.minutes for s in segs)
    dist_km = total_m() / 1000.0
    # C12
    if total_min < T - cfg.TIME_UNFILLED_TOL_MIN:
        flags.append(f"time_unfilled:{T - total_min:.0f}min")
    # C8 소프트 플래그 (지난주 거리가 0이면 비율을 정의할 수 없어 건너뜀)
    if state.weekly_km_prev > 0 and state.weekly_km_cur + dist_km > cfg.WEEKLY_INCREASE_FLAG * state.weekly_km_prev:
        flags.append("weekly_increase_gt_20pct")

    segments = tuple(
        Segment(label=s.label, minutes=s.minutes, pace_sec_km=pace_sec_per_km(s.speed_mpm),
                pct_vdot=s.pct, hr_bpm=hr_target_for_pct(s.pct, hrmax, cfg))
        for s in segs
    )
    return Prescription(
        prescription_id=prescription_id,
        user_id=state.user_id,
        created_at=created_at,
        requested_zone=requested,
        zone=z,
        available_min=T,
        state_snapshot={
            "vdot": vdot, "hrmax": hrmax, "longest_30d_km": state.longest_30d_km,
            "weekly_km_prev": state.weekly_km_prev, "weekly_km_cur": state.weekly_km_cur,
        },
        segments=segments,
        total_min=total_min,
        dist_km=dist_km,
        avg_pace_sec_km=(total_min * 60.0 / dist_km) if dist_km > 0 else None,
        capped=capped,
        flags=tuple(flags),
        confidence=state.confidence,
        algo_version=ALGO_VERSION,
        config_hash=config_hash(cfg),
    )
