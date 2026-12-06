"""모듈 D — 사후 처리와 러너 상태 갱신 (§7, v0.2).

파이프라인(§7.1): 정제·품질 → 스플릿·지표 → 세그먼트 정렬 + 컴플라이언스(§7.10, 페이스만) → 심박 상태 지표(§7.11)
→ VDOT 추정(상태 '높음' 러닝은 A경로 제외) → EMA·변화 상한 → HRmax → 거리·부하 → 플래그·신뢰도 → 재테스트 일정.
``process_run(state, run, prescription, prior_runs) -> StateDelta`` 후 ``apply_delta(state, delta)``로 반영한다.
"""

from __future__ import annotations

import statistics
from datetime import date, timedelta
from typing import Sequence

from .compliance import align_segments, judge_compliance
from .condition import assess_condition
from .config import DEFAULT_CONFIG, Config
from .core.formulas import speed_mpm_from_pace, vo2_at_speed
from .metrics import comfortable_km, derive_load, edwards_trimp, longest_30d_km, srpe_load, weekly_km
from .quality import (
    best_km_split,
    clean_gps,
    clean_hr,
    drift_filter,
    km_splits,
    make_chart_series,
    make_splits,
    mean_hr,
    normalize_samples,
    ranking_curve,
    steady_splits,
    sustained_peak_hr,
)
from .schemas import (
    QUALITY_ZONES,
    Confidence,
    HrVo2Baseline,
    Prescription,
    Quality,
    RunAnalysis,
    RunKind,
    RunMetrics,
    RunRecord,
    RunnerState,
    Split,
    StateDelta,
    Tier,
    VdotChange,
)
from .test_model import tier_for

HARD_TEST_KINDS = (RunKind.TEST_6MIN, RunKind.TEST_12MIN, RunKind.RETEST_12MIN)
STAIRCASE_LABELS = ("T", "I")


# ---------------------------------------------------------------- (1)(2)(3)(3b) 정제·지표·정렬·판정·상태

def analyze_run(run: RunRecord, prescription: Prescription | None, state: RunnerState,
                cfg: Config = DEFAULT_CONFIG) -> RunAnalysis:
    samples, hr_q_computed = clean_hr(run.samples, cfg)
    hr_q = run.hr_quality if run.hr_quality is not None else hr_q_computed  # 어댑터 판정 우선 (§2.5)
    samples, pauses, gps_q = clean_gps(samples, run.pauses, cfg, run.distance_source)
    samples = normalize_samples(samples, pauses)
    has_series = len(samples) >= 2

    distance = (samples[-1].dist_m - samples[0].dist_m) if has_series else run.distance_m
    duration = (samples[-1].t_active_s or 0.0) if has_series else run.duration_s
    elapsed = run.elapsed_s if run.elapsed_s is not None else (
        samples[-1].t_s if has_series else run.duration_s + sum(p.seconds for p in pauses))
    avg_hr = mean_hr(samples) if hr_q == Quality.OK else None
    peak = sustained_peak_hr(samples, cfg) if hr_q == Quality.OK else None

    splits = make_splits(samples, pauses, cfg) if has_series else ()
    kms = km_splits(ranking_curve(samples, pauses), cfg) if has_series else ()
    chart = make_chart_series(samples, pauses, cfg) if has_series else ()
    steady = steady_splits(splits, state.hrmax, cfg) if hr_q == Quality.OK else ()
    steady, decoupled = drift_filter(steady, cfg)

    aligned, alignment = align_segments(prescription, run, samples, pauses, cfg) if (prescription and has_series) else ((), None)
    compliance = (judge_compliance(aligned, alignment or "planned", run.rpe_cr10, cfg,
                                   distance_source=run.distance_source, run_flags=run.flags)
                  if prescription and has_series else None)
    condition = assess_condition(samples, aligned, baseline=state.hr_vo2_baseline, vdot=state.vdot,
                                 vdot_calib=state.vdot_calib, hrmax=state.hrmax, hr_quality=hr_q, cfg=cfg)

    flags: list[str] = []
    if hr_q == Quality.LOW:
        flags.append("hr_quality_low")
    if gps_q == Quality.LOW:
        flags.append("gps_quality_low")
    if decoupled:
        flags.append("decoupling_gt_5pct")
    if compliance is not None:
        flags.extend(f for f in compliance.flags if f.startswith("compliance:"))
    if condition.label is not None:
        flags.append(f"condition:{condition.label}")

    metrics = RunMetrics(
        distance_m=distance,
        duration_s=duration,
        elapsed_s=elapsed,
        avg_pace_sec_km=(duration / (distance / 1000.0)) if distance > 0 else None,
        avg_hr=avg_hr,
        peak_hr_sustained=peak,
        pct_hrmax_avg=(avg_hr / state.hrmax) if avg_hr is not None else None,
        hr_quality=hr_q,
        gps_quality=gps_q,
        pause_count_user=sum(1 for p in pauses if p.type == "user"),
        pause_count_auto=sum(1 for p in pauses if p.type != "user"),
        pause_total_s=max(0.0, elapsed - duration),
        pre_run_hr=run.pre_run_hr,
        srpe_load=srpe_load(run) if run.rpe_cr10 is not None else None,
        trimp_edwards=edwards_trimp(samples, state.hrmax, cfg) if hr_q == Quality.OK and has_series else None,
    )
    return RunAnalysis(run.run_id, metrics, splits, steady, decoupled, aligned, alignment, compliance,
                       condition, pauses, tuple(dict.fromkeys(flags)), kms, best_km_split(kms), chart)


# ---------------------------------------------------------------- (4) VDOT 추정

def passive_vdot_hr(steady: Sequence[Split], baseline: HrVo2Baseline, vdot_calib: float,
                    cfg: Config = DEFAULT_CONFIG) -> float | None:
    """§7.4-A 개인 기준선 비율법. 유효 스플릿 < MIN_STEADY_SPLITS면 None."""
    ratios: list[float] = []
    for s in steady:
        if s.pace_sec_km is None or s.avg_hr is None:
            continue
        base = baseline.vo2(s.avg_hr)
        if base <= 0:
            continue
        ratios.append(vo2_at_speed(speed_mpm_from_pace(s.pace_sec_km), cfg) / base)
    if len(ratios) < cfg.MIN_STEADY_SPLITS:
        return None
    return vdot_calib * statistics.median(ratios)


def staircase_vdot(analysis: RunAnalysis, run: RunRecord, state: RunnerState,
                   cfg: Config = DEFAULT_CONFIG) -> tuple[float | None, str | None]:
    """§7.4-B 컴플라이언스 계단 (Z4/Z5 처방 세션 전용). §7.10-④: 정렬된 세그먼트 지표에서 읽는다.
    반환 (vdot_passive, 미갱신 사유)."""
    mains = [sg for sg in analysis.aligned if sg.label in STAIRCASE_LABELS]
    if not mains:
        return None, "no_update:no_quality_main_set"
    planned = sum(sg.planned_min for sg in mains)
    completion = sum(sg.completion * sg.planned_min for sg in mains) / planned if planned > 0 else 0.0
    devs = [(sg.pace_dev, sg.planned_min) for sg in mains if sg.pace_dev is not None]
    dev = sum(d * w for d, w in devs) / sum(w for _, w in devs) if devs else None
    rpe = run.rpe_cr10

    failed = (completion < cfg.STAIRCASE_COMPLETION
              or (dev is not None and dev > cfg.STAIRCASE_PACE_TOL_FAIL)
              or (rpe is not None and rpe >= cfg.STAIRCASE_RPE_FAIL))
    if failed:
        return state.vdot - cfg.STAIRCASE_DOWN, None
    succeeded = (dev is not None and dev <= cfg.STAIRCASE_PACE_TOL_OK
                 and rpe is not None and rpe <= cfg.STAIRCASE_RPE_OK)
    if succeeded:
        return state.vdot + cfg.STAIRCASE_UP, None
    return None, "no_update:staircase_neutral"


def estimate_passive_vdot(analysis: RunAnalysis, run: RunRecord, prescription: Prescription | None,
                          state: RunnerState, cfg: Config = DEFAULT_CONFIG
                          ) -> tuple[float | None, str | None, tuple[str, ...]]:
    """반환 (vdot_passive, method, flags). method ∈ {"hr_ratio", "staircase", None}."""
    if analysis.metrics.hr_quality == Quality.OK and state.hr_vo2_baseline is not None:
        if analysis.condition.excluded_from_vdot:  # §7.11-(b)
            return None, None, ("no_update:condition_high",)
        v = passive_vdot_hr(analysis.steady_splits, state.hr_vo2_baseline, state.vdot_calib, cfg)
        if v is None:
            return None, None, ("no_update:insufficient_steady_splits",)
        return v, "hr_ratio", ()
    if prescription is None or prescription.zone not in QUALITY_ZONES:
        return None, None, ("no_update:no_hr_and_no_quality_prescription",)
    v, reason = staircase_vdot(analysis, run, state, cfg)
    if v is None:
        return None, None, (reason or "no_update",)
    return v, "staircase", ()


# ---------------------------------------------------------------- (5) EMA·변화 상한, 공백

def rate_limited_delta(delta: float, changes: Sequence[VdotChange], run_date: date,
                       cfg: Config = DEFAULT_CONFIG) -> tuple[float, bool]:
    """최근 14일 누적 변화가 ±VDOT_RATE_LIMIT_14D를 넘지 않도록 delta를 자른다. 반환 (허용 delta, 잘렸는지)."""
    lo = run_date - timedelta(days=cfg.RATE_LIMIT_WINDOW_D)
    used = sum(c.delta for c in changes if lo < c.at <= run_date)
    limit = cfg.VDOT_RATE_LIMIT_14D
    if delta >= 0:
        allowed = min(delta, max(0.0, limit - used))
    else:
        allowed = max(delta, min(0.0, -limit - used))
    return allowed, abs(allowed - delta) > 1e-12


def apply_detraining(state: RunnerState, gap_days: int, as_of: date,
                     cfg: Config = DEFAULT_CONFIG) -> tuple[RunnerState, tuple[str, ...]]:
    """§7.9 공백: vdot × (1 − 0.02 × (공백 주 − 2)), 하한 0.90·vdot, 재테스트 예약. 변화 원장에는 기록하지 않음."""
    weeks = gap_days // 7
    factor = min(1.0, max(cfg.DETRAIN_FLOOR, 1.0 - cfg.DETRAIN_PER_WEEK * (weeks - 2)))
    new_vdot = state.vdot * factor
    shift = new_vdot - state.vdot
    lo, hi = state.vdot_band
    new_state = state.replace(vdot=new_vdot, vdot_band=(lo + shift, hi + shift), next_test_due_at=as_of)
    return new_state, (f"detraining_applied:{weeks}w", "retest_due_gap")


# ---------------------------------------------------------------- 전체 파이프라인

def process_run(state: RunnerState, run: RunRecord, prescription: Prescription | None,
                prior_runs: Sequence[RunRecord] = (), cfg: Config = DEFAULT_CONFIG) -> StateDelta:
    """러닝 1회 → StateDelta. ``prior_runs``는 이 러닝 이전의 모든 로그(거리·부하 지표용)."""
    flags: list[str] = []
    run_date = run.started_date
    st = state
    detrained: float | None = None

    if st.last_run_at is not None:
        gap = (run_date - st.last_run_at).days
        if gap >= cfg.DETRAIN_START_D:
            st, detrain_flags = apply_detraining(st, gap, run_date, cfg)
            detrained = st.vdot
            flags.extend(detrain_flags)

    analysis = analyze_run(run, prescription, st, cfg)
    flags.extend(analysis.flags)
    passive, method, est_flags = estimate_passive_vdot(analysis, run, prescription, st, cfg)
    flags.extend(est_flags)

    vdot_after = st.vdot
    band = st.vdot_band
    changes = st.vdot_changes
    next_due = st.next_test_due_at
    if passive is not None:
        # 계단(§7.4-B)은 이미 "세션 단위 증분"이므로 그대로 적용, 기준선 비율법은 EMA(§7.5)
        target = passive if method == "staircase" else st.vdot + cfg.EMA_ALPHA * (passive - st.vdot)
        allowed, limited = rate_limited_delta(target - st.vdot, changes, run_date, cfg)
        if limited:
            flags.append("vdot_rate_limited")
        vdot_after = st.vdot + allowed
        changes = changes + (VdotChange(run_date, allowed),)
        half = max(cfg.VDOT_BAND_MIN_HALF, (band[1] - band[0]) / 2.0 * cfg.VDOT_BAND_SHRINK)
        band = (vdot_after - half, vdot_after + half)
        if abs(passive - st.vdot_calib) > cfg.PASSIVE_DRIFT_RETEST:
            flags.append("passive_drift_gt_2")
            next_due = run_date if next_due is None else min(next_due, run_date)

    # (6) HRmax
    hrmax_obs, hrmax = st.hrmax_obs, st.hrmax
    peak = analysis.metrics.peak_hr_sustained
    if peak is not None and peak <= cfg.HRMAX_CEIL and peak > st.hrmax:
        flags.append(f"hrmax_updated:{st.hrmax}->{peak}")
        hrmax_obs, hrmax = peak, peak

    # (7) 거리·부하
    all_runs = tuple(prior_runs) + (run,)
    longest = longest_30d_km(all_runs, run_date, cfg)
    prev_km, cur_km = weekly_km(all_runs, run_date)
    comfortable = comfortable_km(all_runs, run_date, st.comfortable_km, cfg)
    load = derive_load(all_runs, run_date, hrmax, cfg)

    # (8) 플래그
    if prev_km > 0 and cur_km > cfg.WEEKLY_INCREASE_FLAG * prev_km:
        flags.append("weekly_increase_gt_20pct")
    is_hard = (prescription is not None and prescription.zone in QUALITY_ZONES) or run.kind in HARD_TEST_KINDS
    last_hard = st.last_hard_run_at
    if is_hard:
        if last_hard is not None and run.started_at - last_hard < timedelta(hours=cfg.HARD_INTERVAL_H):
            flags.append("hard_within_48h")
        last_hard = run.started_at

    # (9) 재테스트 일정
    if st.next_test_due_at is not None and run_date >= st.next_test_due_at:
        flags.append("retest_due")
    if st.last_test_at is not None and (run_date - st.last_test_at).days >= cfg.RETEST_MAX_GAP_D:
        flags.append("retest_overdue")
        next_due = run_date if next_due is None else min(next_due, run_date)

    if method == "hr_ratio":
        confidence = Confidence.HIGH if analysis.metrics.gps_quality != Quality.LOW else Confidence.MEDIUM
    elif method == "staircase":
        confidence = Confidence.MEDIUM
    else:
        confidence = Confidence.LOW

    return StateDelta(
        run_id=run.run_id,
        run_date=run_date,
        vdot_before=state.vdot,
        vdot_after=vdot_after,
        vdot_band_after=band,
        vdot_passive=passive,
        passive_method=method,
        vdot_changes_after=changes,
        hrmax_obs_after=hrmax_obs,
        hrmax_after=hrmax,
        longest_30d_km=longest,
        weekly_km_prev=prev_km,
        weekly_km_cur=cur_km,
        comfortable_km=comfortable,
        load=load,
        next_test_due_at=next_due,
        last_hard_run_at=last_hard,
        detrained_vdot=detrained,
        confidence=confidence,
        flags=tuple(dict.fromkeys(flags)),
        analysis=analysis,
    )


def apply_delta(state: RunnerState, delta: StateDelta, cfg: Config = DEFAULT_CONFIG) -> RunnerState:
    """StateDelta를 반영. beginner 능력 등급은 다음 재테스트까지 유지한다."""
    tier = state.tier if state.tier == Tier.BEGINNER else tier_for(delta.vdot_after, True, cfg)
    return state.replace(
        vdot=delta.vdot_after,
        vdot_band=delta.vdot_band_after,
        vdot_changes=delta.vdot_changes_after,
        hrmax_obs=delta.hrmax_obs_after,
        hrmax=delta.hrmax_after,
        longest_30d_km=delta.longest_30d_km,
        weekly_km_prev=delta.weekly_km_prev,
        weekly_km_cur=delta.weekly_km_cur,
        comfortable_km=delta.comfortable_km,
        load=delta.load,
        next_test_due_at=delta.next_test_due_at,
        last_hard_run_at=delta.last_hard_run_at,
        last_run_at=delta.run_date,
        tier=tier,
        flags=delta.flags,
    )
