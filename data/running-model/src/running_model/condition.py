"""§7.11 심박 상태 지표 — "그날 몸 상태". 판정(§7.10)에는 섞지 않는다.

hr_cost_ratio = median(실제 HR / 기대 HR). 기대 HR은 테스트 시점 HR–VO2 직선을 현재 VDOT로 스케일한 값:
  r = vdot / vdot_calib ;  기대 HR(페이스 p) = (VO2(p)/r − a)/b
용도: (a) 표시, (b) '높음'이면 §7.4-A 패시브 VDOT 갱신 제외, (c) 로그.
"""

from __future__ import annotations

import statistics
from typing import Sequence

from .config import DEFAULT_CONFIG, Config
from .core.formulas import vo2_at_speed
from .schemas import AlignedSegment, ConditionResult, Confidence, HrVo2Baseline, Quality, Sample


def _windows(aligned: Sequence[AlignedSegment], total_active: float,
             cfg: Config) -> list[tuple[float, float]]:
    """대상 구간: 각 세그먼트의 첫 90초 제외, jog 제외. 처방이 없으면 러닝 전체를 한 세그먼트로 본다 [H]."""
    out: list[tuple[float, float]] = []
    sources = [(sg.start_active_s, sg.end_active_s) for sg in aligned
               if sg.label != "jog" and sg.start_active_s is not None and sg.end_active_s is not None]
    if not aligned:
        sources = [(0.0, total_active)]
    for st, en in sources:
        st2 = st + cfg.CONDITION_SEG_HEAD_EXCLUDE_S
        if en - st2 >= cfg.CONDITION_MIN_SEGMENT_S:
            out.append((st2, min(en, total_active)))
    return out


def assess_condition(samples: Sequence[Sample], aligned: Sequence[AlignedSegment], *, baseline: HrVo2Baseline | None,
                     vdot: float, vdot_calib: float, hrmax: int, hr_quality: Quality,
                     cfg: Config = DEFAULT_CONFIG) -> ConditionResult:
    """``samples``는 ``quality.normalize_samples``를 거친 것(t_active_s·speed_mps 채워짐)이어야 한다."""
    def skipped(reason: str) -> ConditionResult:
        return ConditionResult(None, None, None, False, reason, 0, Confidence.LOW, (f"condition:{reason}",))

    if hr_quality == Quality.NONE:
        return skipped("no_hr")
    if hr_quality != Quality.OK:
        return skipped("hr_quality_low")
    if baseline is None:
        return skipped("no_baseline")
    if len(samples) < 2:
        return skipped("insufficient_steady_hr")

    total_active = samples[-1].t_active_s or 0.0
    r = vdot / vdot_calib if vdot_calib > 0 else 1.0
    lo, hi = cfg.STEADY_HR_RANGE
    ratios: list[float] = []
    eff_first: list[float] = []
    eff_second: list[float] = []
    for st, en in _windows(aligned, total_active, cfg):
        mid = (st + en) / 2.0
        for s in samples:
            if s.t_active_s is None or not (st <= s.t_active_s < en):
                continue
            if s.hr is None or s.hr_stale or not s.speed_mps or s.speed_mps <= 0:
                continue
            if not (lo <= s.hr / hrmax <= hi):
                continue
            vo2 = vo2_at_speed(s.speed_mps * 60.0, cfg)
            hr_expected = baseline.hr_for_vo2(vo2 / r)
            if hr_expected <= 0:
                continue
            ratios.append(s.hr / hr_expected)
            (eff_first if s.t_active_s < mid else eff_second).append(s.speed_mps / s.hr)

    if len(ratios) < cfg.CONDITION_MIN_SAMPLES:
        return skipped("insufficient_steady_hr")
    ratio = statistics.median(ratios)
    if eff_first and eff_second:
        first = statistics.fmean(eff_first)
        decoupling = (first - statistics.fmean(eff_second)) / first if first > 0 else 0.0
    else:
        decoupling = 0.0
    dev = ratio - 1.0
    label = next(lbl for th, lbl in cfg.CONDITION_LEVELS if dev <= th)
    high_label = cfg.CONDITION_LEVELS[-1][1]
    if decoupling > cfg.CONDITION_DECOUPLING_TH and label != high_label:
        label = high_label
    confidence = Confidence.HIGH if len(ratios) >= cfg.CONDITION_HIGH_CONFIDENCE_SAMPLES else Confidence.MEDIUM
    return ConditionResult(
        hr_cost_ratio=ratio, decoupling_pct=decoupling * 100.0, label=label,
        excluded_from_vdot=(label == high_label), reason=None, sample_count=len(ratios),
        confidence=confidence, flags=(f"condition:{label}",),
    )
