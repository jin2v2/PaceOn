"""§7.10 컴플라이언스 판정 — "계획대로 뛰었나". 페이스와 완료율만 쓴다. 심박은 §7.11로 분리.

① 세그먼트 정렬(events/planned, 활동 시간축) → ② 세그먼트 합격·점수 → ③ 세션 점수·라벨·방향 태그.
"""

from __future__ import annotations

import statistics
from typing import Sequence

from .config import DEFAULT_CONFIG, Config
from .core.zones import zone_for_pct_vdot
from .quality import active_position, dist_at_active
from .schemas import (
    MAIN_LABELS,
    AlignedSegment,
    ComplianceResult,
    Confidence,
    Pause,
    Prescription,
    RunRecord,
    Sample,
)


def _segment_score(label: str, pace_dev: float | None, completion: float, tol: tuple[float, float, float] | None,
                   *, pace_judged: bool, cfg: Config) -> tuple[float | None, bool | None, str | None]:
    """반환 (점수, 합격, 방향 태그). tol이 None이면 판정 대상 아님."""
    if tol is None:
        return None, None, None
    fast, slow, comp_min = tol
    tag: str | None = None
    if not pace_judged or pace_dev is None:  # 트레드밀/거리 없음 → 완료율만
        score = 100.0 * completion
        passed = completion >= comp_min
        return score, passed, None
    if fast <= pace_dev <= slow:
        pace_score = 100.0
        in_range = True
    else:
        in_range = False
        if pace_dev < fast:
            excess, width, tag = fast - pace_dev, abs(fast), "too_fast"
        else:
            excess, width, tag = pace_dev - slow, slow, "too_slow"
        pace_score = max(0.0, 100.0 - cfg.COMPLIANCE_PACE_PENALTY * excess / max(1e-6, width))
    score = pace_score * (completion / comp_min if completion < comp_min else 1.0)
    return score, in_range and completion >= comp_min, tag


def align_segments(prescription: Prescription, run: RunRecord, samples: Sequence[Sample], pauses: Sequence[Pause],
                   cfg: Config = DEFAULT_CONFIG, *, hilly: bool = False) -> tuple[tuple[AlignedSegment, ...], str]:
    """§7.10-①② 세그먼트 경계 결정 + 실제 지표 + 세그먼트 합격/점수. 반환 (세그먼트들, alignment).

    폰 이벤트(segment_start/end)가 있으면 ``events``, 없으면 계획 시간을 활동 시간축에 순서대로 얹는다(``planned``).
    ``samples``는 ``quality.normalize_samples``를 거친 것이어야 한다.
    """
    segs = prescription.segments
    total_active = samples[-1].t_active_s if len(samples) >= 2 and samples[-1].t_active_s is not None else run.duration_s
    starts = {e.idx: e.t_active_s for e in run.events if e.type == "segment_start"}
    ends = {e.idx: e.t_active_s for e in run.events if e.type == "segment_end"}
    if starts or ends:
        alignment = "events"
        bounds = [(starts.get(i), ends.get(i)) for i in range(len(segs))]
    else:
        alignment = "planned"
        bounds = []
        t = 0.0
        for sg in segs:
            bounds.append((t, min(t + sg.minutes * 60.0, total_active)))
            t += sg.minutes * 60.0
    pause_positions = [(active_position(p.start_s, pauses), p.type) for p in pauses]
    pace_judged = run.distance_source != "manual"

    out: list[AlignedSegment] = []
    for i, (sg, (st, en)) in enumerate(zip(segs, bounds)):
        tol = cfg.COMPLIANCE_TOL.get(sg.label)
        if tol is not None and hilly:
            tol = (tol[0] - cfg.COMPLIANCE_HILLY_EXTRA_TOL, tol[1] + cfg.COMPLIANCE_HILLY_EXTRA_TOL, tol[2])
        zone = zone_for_pct_vdot(sg.pct_vdot, cfg)
        if st is None or en is None or en <= st or st >= total_active:
            score, passed, _ = _segment_score(sg.label, None, 0.0, tol, pace_judged=pace_judged, cfg=cfg)
            out.append(AlignedSegment(i, sg.label, zone, sg.minutes, sg.pace_sec_km, sg.pct_vdot, st, en,
                                      0.0, 0.0, None, None, 0.0, None, 0, tol[:2] if tol else None, passed, score))
            continue
        dur = en - st
        d = dist_at_active(samples, en) - dist_at_active(samples, st)
        pace = dur / (d / 1000.0) if d > 0 else None
        dev = (pace - sg.pace_sec_km) / sg.pace_sec_km if pace is not None else None
        hrs = [s.hr for s in samples if s.hr is not None and not s.hr_stale
               and s.t_active_s is not None and st <= s.t_active_s < en]
        user_pauses = sum(1 for pos, kind in pause_positions if kind == "user" and st <= pos < en)
        completion = min(1.0, dur / (sg.minutes * 60.0)) if sg.minutes > 0 else 1.0
        score, passed, _ = _segment_score(sg.label, dev, completion, tol, pace_judged=pace_judged, cfg=cfg)
        out.append(AlignedSegment(
            idx=i, label=sg.label, zone=zone, planned_min=sg.minutes, planned_pace_sec_km=sg.pace_sec_km,
            pct_vdot=sg.pct_vdot, start_active_s=st, end_active_s=en, actual_min=dur / 60.0, actual_distance_m=d,
            actual_pace_sec_km=pace, pace_dev=dev, completion=completion,
            avg_hr=statistics.fmean(hrs) if hrs else None, user_pauses=user_pauses,
            tol=tol[:2] if tol else None, passed=passed, score=score,
        ))
    return tuple(out), alignment


def judge_compliance(aligned: Sequence[AlignedSegment], alignment: str, rpe_cr10: float | None,
                     cfg: Config = DEFAULT_CONFIG, *, distance_source: str = "gps",
                     run_flags: Sequence[str] = ()) -> ComplianceResult:
    """§7.10-③ 세션 점수(본세트 0.7 + WU/CD 0.3, 계획 분 가중) · 라벨 · 방향 태그."""
    tags: set[str] = set()
    main_scores: list[tuple[float, float]] = []
    aux_scores: list[tuple[float, float]] = []
    pace_judged = distance_source != "manual"
    for sg in aligned:
        tol = cfg.COMPLIANCE_TOL.get(sg.label)
        if tol is None or sg.score is None:
            continue
        _, _, tag = _segment_score(sg.label, sg.pace_dev, sg.completion, (*sg.tol, tol[2]) if sg.tol else tol,
                                   pace_judged=pace_judged, cfg=cfg)
        if tag:
            tags.add(tag)
        if sg.is_main and sg.completion < cfg.COMPLIANCE_ON_PLAN_MIN_COMPLETION:
            tags.add("cut_short")
        if sg.is_main and sg.user_pauses >= cfg.COMPLIANCE_USER_PAUSES_TAG:
            tags.add("paused_often")
        (main_scores if sg.is_main else aux_scores).append((sg.score, sg.planned_min))

    def wavg(xs: list[tuple[float, float]]) -> float | None:
        total = sum(w for _, w in xs)
        return sum(s * w for s, w in xs) / total if total > 0 else None

    main_avg, aux_avg = wavg(main_scores), wavg(aux_scores)
    if main_avg is None:
        score = aux_avg or 0.0
    elif aux_avg is None:
        score = main_avg
    else:
        score = cfg.COMPLIANCE_MAIN_WEIGHT * main_avg + (1.0 - cfg.COMPLIANCE_MAIN_WEIGHT) * aux_avg

    main_planned = sum(sg.planned_min for sg in aligned if sg.is_main)
    main_completion = (sum(sg.completion * sg.planned_min for sg in aligned if sg.is_main) / main_planned
                       if main_planned > 0 else 0.0)
    if main_completion < cfg.COMPLIANCE_INCOMPLETE_COMPLETION:
        label = "미완료"
    else:
        label = next(lbl for th, lbl in cfg.COMPLIANCE_LABELS if score >= th)
        if label == cfg.COMPLIANCE_LABELS[0][1] and main_completion < cfg.COMPLIANCE_ON_PLAN_MIN_COMPLETION:
            label = cfg.COMPLIANCE_LABELS[1][1]

    # §7.10-④ planned 정렬은 판정 신뢰도를 한 단계 낮춘다. 스트림 절단·수동 거리는 한 단계 더.
    level = 0 if alignment == "events" else 1
    if "session_truncated" in run_flags or not pace_judged:
        level += 1
    confidence = (Confidence.HIGH, Confidence.MEDIUM, Confidence.LOW)[min(level, 2)]
    flags = [f"alignment:{alignment}"] + [f"compliance:{t}" for t in sorted(tags)]
    return ComplianceResult(
        score=score, label=label, main_completion=main_completion, direction_tags=tuple(sorted(tags)),
        alignment=alignment, rpe_used=rpe_cr10, confidence=confidence, flags=tuple(flags),
    )
