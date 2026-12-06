"""모듈 A — 초기 테스트 3회 → 러너 상태 초기화 (§4), 28일 재테스트 재고정 (§7.9).

``init_state_from_tests(profile, runs) -> RunnerState`` / ``retest_from_12min(state, run, recent_runs) -> RunnerState``.
순수 함수. 계산 불가능한 입력(미완주·노력 구간 내 일시정지 등)은 ``TestInvalidError``로 알린다.
"""

from __future__ import annotations

import statistics
from dataclasses import dataclass
from datetime import date, timedelta
from typing import Iterable, Sequence

from .config import DEFAULT_CONFIG, Config
from .core.formulas import (
    bmi as compute_bmi,
    cooper_vo2max,
    critical_speed,
    fit_line,
    hrmax_tanaka,
    pace_for_pct_vdot,
    speed_mpm_from_pace,
    vdot_from_effort,
    vo2_at_speed,
)
from .formatting import fmt_pace
from .metrics import comfortable_km, derive_load, longest_30d_km, weekly_km
from .quality import (
    clean_gps,
    clean_hr,
    make_splits,
    mean_hr,
    normalize_samples,
    pause_overlap,
    paused_seconds_before,
    steady_splits,
    sustained_peak_hr,
    walking_seconds,
    window_distance,
)
from .schemas import (
    Confidence,
    HrVo2Baseline,
    Pause,
    Quality,
    RunKind,
    RunRecord,
    RunnerState,
    Sample,
    TestInvalidError,
    Tier,
    UserProfile,
)

# §4.5: 신뢰도 계산에서 제외되는 데이터 품질·프로필 플래그
QUALITY_ONLY_FLAGS = frozenset({"gps_low", "hr_low", "bmi_high"})


@dataclass(frozen=True)
class EffortWindow:
    start_s: float
    end_s: float
    distance_m: float
    samples: tuple[Sample, ...]  # 정제된 샘플 중 창 안의 것
    paused_s: float = 0.0  # 창과 겹친 정지 합계(허용치 안)


@dataclass(frozen=True)
class R1Summary:
    distance_m: float
    moving_s: float
    pace_sec_km: float | None
    avg_hr_after_skip: float | None
    walking_min: float
    completed: bool
    continuous: bool
    hr_quality: Quality
    gps_quality: Quality
    paused_s: float = 0.0  # 버튼 없이 멈춘 시간 합계(허용치로 따지는 값)


# ---------------------------------------------------------------- 공통 헬퍼

def _cleaned(run: RunRecord, cfg: Config) -> tuple[tuple[Sample, ...], tuple[Pause, ...], Quality, Quality]:
    samples, hr_q = clean_hr(run.samples, cfg)
    samples, pauses, gps_q = clean_gps(samples, run.pauses, cfg, run.distance_source)
    return samples, pauses, hr_q, gps_q


def _run_distance_m(run: RunRecord, samples: Sequence[Sample]) -> float:
    return (samples[-1].dist_m - samples[0].dist_m) if len(samples) >= 2 else run.distance_m


def effort_window(run: RunRecord, minutes: float, cfg: Config = DEFAULT_CONFIG) -> EffortWindow:
    """``effort_start_s``부터 ``minutes``분의 최대 노력 구간 거리. 미완주이거나 구간과 겹친 정지(버튼·자동)가
    허용치를 넘으면 무효. 멈춘 시간도 벽시계 구간에 남으므로 거리는 그만큼 짧게 잡힌다."""
    start = run.effort_start_s
    end = start + minutes * 60.0
    samples, pauses, _, _ = _cleaned(run, cfg)
    paused = pause_overlap(pauses, start, end)
    if paused > cfg.TEST_PAUSE_TOL_S:
        raise TestInvalidError(f"{run.run_id}: {paused:g}s paused inside the {minutes:g}-min effort",
                               reason_code="TEST_EFFORT_PAUSED")
    if samples:
        if samples[-1].t_s < end - cfg.TEST_DURATION_TOL_S:
            raise TestInvalidError(f"{run.run_id}: {minutes:g}-min effort not completed",
                                   reason_code="TEST_EFFORT_INCOMPLETE")
        return EffortWindow(start, end, window_distance(samples, start, end),
                            tuple(s for s in samples if start <= s.t_s <= end), paused)
    # 샘플이 없으면 기록 전체가 노력 구간이어야 한다
    if start != 0 or abs(run.duration_s - minutes * 60.0) > cfg.TEST_DURATION_TOL_S:
        raise TestInvalidError(f"{run.run_id}: no samples and duration != {minutes:g} min",
                               reason_code="TEST_EFFORT_INPUT_INCOMPLETE")
    return EffortWindow(0.0, end, run.distance_m, (), paused)


def summarize_r1(run: RunRecord, cfg: Config = DEFAULT_CONFIG) -> R1Summary:
    samples, pauses, hr_q, gps_q = _cleaned(run, cfg)
    distance = _run_distance_m(run, samples)
    # 활동 시간: 시계열이 있으면 정제 후 활동 시간축 끝값(GPS 정지 감지 pause 포함), 없으면 기록값
    moving = normalize_samples(samples, pauses)[-1].t_active_s if len(samples) >= 2 else run.duration_s
    moving = moving if moving is not None else run.duration_s
    # 버튼 정지는 워치도 빼고 그만큼 더 뛰게 한다. 버튼 없이 멈춘 시간은 워치가 활동으로 셌으므로
    # 시간 판정에 되돌려 넣고 허용치로 따로 따진다.
    # 서 있다가 버튼을 누르면 정제 후 한 정지로 합쳐지므로, 버튼 정지 시간은 합치기 전 입력 원본에서 잰다.
    stopped = 0.0
    if len(samples) >= 2:
        end = samples[-1].t_s
        buttons = paused_seconds_before(end, [p for p in run.pauses if p.type == "user"])
        # 입력 시각은 ms 단위다. 합계끼리 뺀 부동소수 잔차가 멈춘 시간으로 읽히지 않게 ms로 반올림한다
        stopped = max(0.0, round(end - buttons - moving, 3))
    completed = moving + stopped >= cfg.EASY_TEST_MIN * 60.0 - cfg.TEST_DURATION_TOL_S
    walking = walking_seconds(samples, pauses, cfg) / 60.0 if len(samples) >= 2 else 0.0
    pace = moving / (distance / 1000.0) if distance > 0 else None
    return R1Summary(
        distance_m=distance, moving_s=moving, pace_sec_km=pace,
        avg_hr_after_skip=mean_hr(samples, cfg.R1_HR_SKIP_S) if hr_q == Quality.OK else None,
        walking_min=walking, completed=completed,
        continuous=completed and pace is not None and walking <= cfg.R1_WALK_MAX_MIN,
        hr_quality=hr_q, gps_quality=gps_q, paused_s=stopped,
    )


def pacing_failed_12(window: EffortWindow, cfg: Config = DEFAULT_CONFIG) -> bool:
    """앞 3분 평균 페이스가 뒤 3분보다 15% 이상 빠름 (초반 과속). [H]"""
    if not window.samples:
        return False
    w = cfg.PACING_WINDOW_MIN * 60.0
    first = window_distance(window.samples, window.start_s, window.start_s + w)
    last = window_distance(window.samples, window.end_s - w, window.end_s)
    return last > 0 and first / last >= cfg.PACING_FAIL_RATIO


def validate_r1(run: RunRecord, cfg: Config = DEFAULT_CONFIG) -> R1Summary:
    """걷기는 허용하되 20분 활동 시간과 유효 거리가 있어야 R1 완료로 인정한다.
    버튼 없이 멈춘 시간이 허용치를 넘어도 무효다(버튼 정지는 워치가 그만큼 더 뛰게 하므로 세지 않는다)."""
    summary = summarize_r1(run, cfg)
    if summary.paused_s > cfg.TEST_PAUSE_TOL_S:
        raise TestInvalidError(f"{run.run_id}: {summary.paused_s:g}s stopped without pausing in the 20-min easy test",
                               reason_code="TEST_EASY20_PAUSED")
    if not summary.completed:
        raise TestInvalidError(f"{run.run_id}: 20-min easy test not completed",
                               reason_code="TEST_EASY20_INCOMPLETE")
    if summary.pace_sec_km is None:
        raise TestInvalidError(f"{run.run_id}: easy test requires positive distance",
                               reason_code="TEST_EASY20_INPUT_INCOMPLETE")
    return summary


def tier_for(vdot: float, r1_continuous: bool, cfg: Config = DEFAULT_CONFIG) -> Tier:
    lo, hi = cfg.TIER_BOUNDS
    if not r1_continuous or vdot < lo:
        return Tier.BEGINNER
    return Tier.INTERMEDIATE if vdot <= hi else Tier.ADVANCED


def confidence_from_flags(flags: Iterable[str]) -> Confidence:
    n = sum(1 for f in flags if f not in QUALITY_ONLY_FLAGS)
    if n == 0:
        return Confidence.HIGH
    return Confidence.MEDIUM if n == 1 else Confidence.LOW


def initial_band(vdot: float, confidence: Confidence, cfg: Config = DEFAULT_CONFIG) -> tuple[float, float]:
    half = cfg.VDOT_BAND_INIT[confidence.value]
    return vdot - half, vdot + half


# ---------------------------------------------------------------- 모듈 A

def init_state_from_tests(profile: UserProfile, runs: Sequence[RunRecord], cfg: Config = DEFAULT_CONFIG, *,
                          as_of: date | None = None) -> RunnerState:
    """R1(편한 20분)·R2(6분 최대)·R3(12분 최대) → RunnerState. 같은 종류가 여러 개면 마지막 것을 쓴다.

    R1의 걷기 여부·심박 유무와 관계없이 세 테스트가 모두 필요하다.
    VDOT는 R2·R3로 추정하고 R1은 개인 심박 기준·지속 능력·등급에 사용한다.
    """
    ordered = sorted(runs, key=lambda r: (r.started_at, r.run_id))
    by_kind: dict[RunKind, RunRecord] = {}
    for r in ordered:
        by_kind[RunKind(r.kind)] = r
    r1 = by_kind.get(RunKind.TEST_EASY20)
    if r1 is None:
        raise TestInvalidError("test_easy20 (R1) is required")
    r2 = by_kind.get(RunKind.TEST_6MIN)
    r3 = by_kind.get(RunKind.TEST_12MIN)
    if r2 is None or r3 is None:
        raise TestInvalidError("test_6min (R2) and test_12min (R3) are required")

    hrmax_pred = hrmax_tanaka(profile.age, cfg)
    body_mass_index = compute_bmi(profile.weight_kg, profile.height_cm)
    r1s = validate_r1(r1, cfg)

    flags: list[str] = []
    rationale: list[str] = []
    if not r1s.continuous:
        flags.append("easy20_not_continuous")
    if r1s.hr_quality == Quality.LOW:
        flags.append("hr_low")
    if r1s.gps_quality == Quality.LOW:
        flags.append("gps_low")
    if body_mass_index >= cfg.BMI_FLAG:
        flags.append("bmi_high")

    hrmax_obs: int | None = None
    baseline: HrVo2Baseline | None = None
    test_runs = [r1, r2, r3]
    t6, t12 = cfg.TEST_DURATIONS_MIN
    w6 = effort_window(r2, t6, cfg)
    w12 = effort_window(r3, t12, cfg)

    vdot6 = vdot_from_effort(w6.distance_m, t6, cfg)
    vdot12 = vdot_from_effort(w12.distance_m, t12, cfg)
    vdot = (vdot6 + vdot12) / 2.0
    cs, d_prime = critical_speed(w6.distance_m, t6 * 60.0, w12.distance_m, t12 * 60.0)
    cooper = cooper_vo2max(w12.distance_m, cfg)

    s2, _, hq2, gq2 = _cleaned(r2, cfg)
    s3, _, hq3, gq3 = _cleaned(r3, cfg)
    hr_peak12 = sustained_peak_hr(s3, cfg) if hq3 == Quality.OK else None
    hrmax_obs = hr_peak12
    hrmax = hrmax_obs if hrmax_obs is not None else int(round(hrmax_pred))

    if hr_peak12 is not None and r1s.avg_hr_after_skip is not None and r1s.pace_sec_km is not None:
        vo2_12 = vo2_at_speed(w12.distance_m / t12, cfg)
        vo2_easy = vo2_at_speed(speed_mpm_from_pace(r1s.pace_sec_km), cfg)
        a, b = fit_line([(hr_peak12, vo2_12), (r1s.avg_hr_after_skip, vo2_easy)])
        baseline = HrVo2Baseline(a, b, hrmax, (float(hr_peak12), vo2_12), (r1s.avg_hr_after_skip, vo2_easy))

    # §4.5 유효성 플래그
    if abs(vdot6 - vdot12) > cfg.VDOT_MISMATCH_TH:
        flags.append("vdot_mismatch")
    if pacing_failed_12(w12, cfg):
        flags.append("pacing_fail_12")
    if any(r.rpe_cr10 is not None and r.rpe_cr10 < cfg.SUBMAX_RPE_TH for r in (r2, r3)):
        flags.append("submax_rpe")
    if hr_peak12 is not None and hr_peak12 < cfg.SUBMAX_HR_RATIO * hrmax_pred:
        flags.append("submax_hr")
    lo, hi = cfg.DPRIME_RANGE_M
    if not (lo <= d_prime <= hi):
        flags.append("d_prime_out_of_range")
    if Quality.LOW in (hq2, hq3) and "hr_low" not in flags:
        flags.append("hr_low")
    if Quality.LOW in (gq2, gq3) and "gps_low" not in flags:
        flags.append("gps_low")
    if r1s.avg_hr_after_skip is not None and r1s.avg_hr_after_skip / hrmax > cfg.EASY_NOT_EASY_HR:
        flags.append("easy_not_easy")
    if r1s.paused_s > 0 or w6.paused_s > 0 or w12.paused_s > 0:
        flags.append("test_paused")  # 허용치 안에서 멈춘 테스트가 있으면 신뢰도를 한 단계 낮춘다
    confidence = confidence_from_flags(flags)
    last_test = max(r.started_date for r in test_runs)
    last_hard = r3.started_at

    diff = abs(vdot6 - vdot12)
    rationale.append(
        f"6분·12분 VDOT 차이 {diff:.2f} → "
        + ("두 테스트 모두 최대 노력으로 판정" if diff <= cfg.VDOT_MISMATCH_TH else "둘 중 하나가 최대 노력이 아닐 수 있음")
    )
    if hr_peak12 is not None:
        rationale.append(f"12분 최고 심박 {hr_peak12} → HRmax로 사용 (나이 공식 예측 {hrmax_pred:.0f})")
    else:
        rationale.append(f"심박 없음 → HRmax는 나이 공식 {hrmax}")
    cs_pace = 1000.0 / cs
    t_pace = pace_for_pct_vdot(cfg.T_PCT, vdot, cfg)
    rationale.append(
        f"CS {fmt_pace(cs_pace)}/km는 T존 페이스({fmt_pace(t_pace)})보다 "
        + ("약간 빠름 → 두 방법 일관" if cs_pace < t_pace else "느림 → 페이싱 확인 필요")
    )

    as_of = as_of or last_test
    all_runs = tuple(ordered)
    prev_km, cur_km = weekly_km(all_runs, as_of)
    return RunnerState(
        user_id=profile.user_id,
        vdot=vdot,
        vdot_band=initial_band(vdot, confidence, cfg),
        vdot_calib=vdot,
        hrmax_pred=hrmax_pred,
        hrmax=hrmax,
        hrmax_obs=hrmax_obs,
        hr_vo2_baseline=baseline,
        cs_mps=cs,
        d_prime_m=d_prime,
        cooper_vo2max=cooper,
        longest_30d_km=longest_30d_km(all_runs, as_of, cfg),
        weekly_km_prev=prev_km,
        weekly_km_cur=cur_km,
        comfortable_km=r1s.distance_m / 1000.0,
        load=derive_load(all_runs, as_of, hrmax, cfg),
        tier=tier_for(vdot, r1s.continuous, cfg),
        confidence=confidence,
        flags=tuple(flags),
        last_test_at=last_test,
        next_test_due_at=last_test + timedelta(days=cfg.RETEST_INTERVAL_D),
        bmi=body_mass_index,
        last_run_at=max(r.started_date for r in all_runs),
        last_hard_run_at=last_hard,
        vdot_changes=(),
        rationale=tuple(rationale),
    )


# ---------------------------------------------------------------- 재테스트 (§7.9)

def _steady_anchor(recent_runs: Iterable[RunRecord], state: RunnerState, as_of: date,
                   cfg: Config) -> tuple[float, float] | None:
    """최근 30일 데일리 러닝의 steady 스플릿에서 (심박 중앙값, VO2 중앙값). 없으면 None."""
    lo = as_of - timedelta(days=cfg.LONGEST_WINDOW_D)
    hrs: list[float] = []
    vo2s: list[float] = []
    for r in recent_runs:
        if r.kind != RunKind.DAILY or not (lo < r.started_date <= as_of):
            continue
        samples, pauses, hq, _ = _cleaned(r, cfg)
        if hq != Quality.OK:
            continue
        for s in steady_splits(make_splits(samples, pauses, cfg), state.hrmax, cfg):
            hrs.append(s.avg_hr)  # type: ignore[arg-type]
            vo2s.append(vo2_at_speed(speed_mpm_from_pace(s.pace_sec_km), cfg))  # type: ignore[arg-type]
    if len(hrs) < cfg.MIN_STEADY_SPLITS:
        return None
    return statistics.median(hrs), statistics.median(vo2s)


def retest_from_12min(state: RunnerState, run: RunRecord, recent_runs: Sequence[RunRecord],
                      cfg: Config = DEFAULT_CONFIG) -> RunnerState:
    """12분 테스트 1회로 vdot_calib·hr_vo2_baseline·hrmax_obs 재고정. 앵커2는 최근 30일 steady 중앙값,
    없으면 이전 앵커2를 유지한다. 14일 변화 원장은 비운다(재테스트는 상한 제외)."""
    t12 = cfg.TEST_DURATIONS_MIN[1]
    w12 = effort_window(run, t12, cfg)
    vdot12 = vdot_from_effort(w12.distance_m, t12, cfg)
    samples, _, hq, gq = _cleaned(run, cfg)
    peak = sustained_peak_hr(samples, cfg) if hq == Quality.OK else None

    hrmax_obs = state.hrmax_obs
    if peak is not None and peak <= cfg.HRMAX_CEIL and (hrmax_obs is None or peak > hrmax_obs):
        hrmax_obs = peak
    hrmax = hrmax_obs if hrmax_obs is not None else int(round(state.hrmax_pred))

    flags: list[str] = []
    if pacing_failed_12(w12, cfg):
        flags.append("pacing_fail_12")
    if run.rpe_cr10 is not None and run.rpe_cr10 < cfg.SUBMAX_RPE_TH:
        flags.append("submax_rpe")
    if peak is not None and peak < cfg.SUBMAX_HR_RATIO * state.hrmax_pred:
        flags.append("submax_hr")
    if hq == Quality.LOW:
        flags.append("hr_low")
    if gq == Quality.LOW:
        flags.append("gps_low")
    if w12.paused_s > 0:
        flags.append("test_paused")
    confidence = confidence_from_flags(flags)

    baseline = state.hr_vo2_baseline
    rationale = [f"재테스트 12분 {w12.distance_m:.0f}m → VDOT {vdot12:.1f} 재고정 (이전 calib {state.vdot_calib:.1f})"]
    if peak is not None:
        vo2_12 = vo2_at_speed(w12.distance_m / t12, cfg)
        low = _steady_anchor(recent_runs, state, run.started_date, cfg)
        source = "최근 30일 steady 중앙값"
        if low is None and baseline is not None:
            low, source = baseline.anchor_low, "이전 앵커 유지"
        if low is not None:
            a, b = fit_line([(float(peak), vo2_12), low])
            baseline = HrVo2Baseline(a, b, hrmax, (float(peak), vo2_12), low)
            rationale.append(f"HR–VO2 기준선 재고정: 앵커1 {peak}bpm, 앵커2 {low[0]:.0f}bpm ({source})")

    as_of = run.started_date
    all_runs = tuple(recent_runs) + (run,)
    prev_km, cur_km = weekly_km(all_runs, as_of)
    return state.replace(
        vdot=vdot12,
        vdot_calib=vdot12,
        vdot_band=initial_band(vdot12, confidence, cfg),
        hrmax_obs=hrmax_obs,
        hrmax=hrmax,
        hr_vo2_baseline=baseline,
        cooper_vo2max=cooper_vo2max(w12.distance_m, cfg),
        longest_30d_km=longest_30d_km(all_runs, as_of, cfg),
        weekly_km_prev=prev_km,
        weekly_km_cur=cur_km,
        comfortable_km=comfortable_km(all_runs, as_of, state.comfortable_km, cfg),
        load=derive_load(all_runs, as_of, hrmax, cfg),
        tier=tier_for(vdot12, True, cfg),
        confidence=confidence,
        flags=tuple(flags),
        last_test_at=as_of,
        next_test_due_at=as_of + timedelta(days=cfg.RETEST_INTERVAL_D),
        last_run_at=as_of,
        last_hard_run_at=run.started_at,
        vdot_changes=(),
        rationale=tuple(rationale),
    )
