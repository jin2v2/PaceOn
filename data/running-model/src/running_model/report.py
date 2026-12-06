"""C층 표시 JSON — 저장 설계 v0.3 §2.7 ``run_reports.report_json``, §2.6 ``runner_state_current.state_json``.

문장은 넣지 않고 ``reason_keys``만 낸다(문구는 앱). 앱은 이 JSON을 계산 없이 그린다.
"""

from __future__ import annotations

from datetime import date, datetime, timezone
from typing import Any, Sequence

from .config import DEFAULT_CONFIG, Config
from .core.formulas import race_time_min
from .core.zones import zone_table
from .metrics import week_start
from .quality import active_position, wall_time_for_moving
from .schemas import ChartPoint, Prescription, RunAnalysis, RunRecord, RunnerState, StateDelta

CONDITION_REASON_KEYS = {
    "낮음": "hr_below_usual",
    "평소 수준": "hr_as_usual",
    "조금 높음": "hr_slightly_above_usual",
    "높음": "hr_well_above_usual",
}


def chart_series_json(points: Sequence[ChartPoint]) -> list[dict[str, Any]]:
    """결과 그래프 전용 ``chart_series``. 1분 ``splits``와 같이 정수로 반올림한다. 테스트 회차 보고도 쓴다."""
    return [
        {
            "t": round(p.t_active_s),
            "pace": None if p.pace_sec_km is None else round(p.pace_sec_km),
            "hr": None if p.avg_hr is None else round(p.avg_hr),
        }
        for p in points
    ]


def _race_equiv(vdot: float, cfg: Config) -> dict[str, int]:
    return {name: int(round(race_time_min(vdot, d, cfg) * 60.0)) for name, d in cfg.REPORT_RACE_DISTANCES_M.items()}


def _verdict(analysis: RunAnalysis) -> dict[str, Any]:
    c = analysis.compliance
    if c is None:
        return {"label": None, "score": None, "reason_keys": ["no_prescription"], "tags": []}
    if c.label == "미완료":
        keys = ["main_set_incomplete"]
    elif not c.direction_tags and all(sg.passed for sg in analysis.aligned if sg.passed is not None):
        keys = ["all_segments_in_range"]
    else:
        keys = list(c.direction_tags) or ["segments_partially_out_of_range"]
    return {"label": c.label, "score": round(c.score, 1), "reason_keys": keys, "tags": list(c.direction_tags)}


def _condition(analysis: RunAnalysis, cfg: Config) -> dict[str, Any]:
    c = analysis.condition
    if c.label is None:
        reason_key = c.reason
    elif (c.label == cfg.CONDITION_LEVELS[-1][1] and c.hr_cost_ratio is not None
          and c.hr_cost_ratio - 1.0 <= cfg.CONDITION_LEVELS[-2][0]):
        reason_key = "hr_drift_high"  # 비율은 높지 않지만 드리프트로 '높음'
    else:
        reason_key = CONDITION_REASON_KEYS.get(c.label, c.label)
    return {
        "label": c.label,
        "hr_cost_ratio": None if c.hr_cost_ratio is None else round(c.hr_cost_ratio, 3),
        "decoupling_pct": None if c.decoupling_pct is None else round(c.decoupling_pct, 1),
        "excluded_from_vdot": c.excluded_from_vdot,
        "reason_key": reason_key,
    }


def _segment_idx_for(t_active: float, analysis: RunAnalysis) -> int | None:
    for sg in analysis.aligned:
        if sg.start_active_s is not None and sg.end_active_s is not None and sg.start_active_s <= t_active < sg.end_active_s:
            return sg.idx
    return None


def _best_km_split(run: RunRecord, analysis: RunAnalysis) -> dict[str, Any] | None:
    """랭킹 PACE metric 후보. 1km 미만이면 None (ranking-contract §4).

    ``ended_at``은 활동 시각 → 벽시계 → 절대시각 순으로 되돌린 실제 구간 종료 시각이며
    발행·업로드 시각이 아니다. 정수 초/km 반올림은 서버가 한다.
    """
    best = analysis.best_km_split
    if best is None:
        return None
    ended_at = None
    if run.session_start_ms is not None:
        wall_s = wall_time_for_moving(best.end_active_s, analysis.pauses)
        ended_at = (datetime.fromtimestamp(run.session_start_ms / 1000.0 + wall_s, tz=timezone.utc)
                    .isoformat().replace("+00:00", "Z"))
    return {
        "split_index": best.index,
        "distance_m": int(round(best.distance_m)),
        "duration_s": round(best.duration_s, 1),
        "pace_sec_km": round(best.pace_sec_km, 1),
        "start_active_s": round(best.start_active_s, 1),
        "end_active_s": round(best.end_active_s, 1),
        "ended_at": ended_at,
    }


def build_run_report(*, run: RunRecord, analysis: RunAnalysis, delta: StateDelta, state_before: RunnerState,
                     state_after: RunnerState, prescription: Prescription | None, all_runs: Sequence[RunRecord],
                     algo_version: str, cfg: Config = DEFAULT_CONFIG) -> dict[str, Any]:
    m = analysis.metrics
    run_date = run.started_date
    ws = week_start(run_date)
    week_sessions = sum(1 for r in all_runs if ws <= r.started_date <= run_date)
    next_due = state_after.next_test_due_at
    changed = abs(delta.vdot_after - delta.vdot_before) >= cfg.LEVEL_CHANGED_MIN_DELTA

    data_notes: list[str] = []
    if m.hr_quality.value != "ok":
        data_notes.append(f"hr_quality_{m.hr_quality.value}")
    if m.gps_quality.value == "low":
        data_notes.append("gps_quality_low")
    if analysis.alignment == "planned":
        data_notes.append("alignment_planned")
    if run.distance_source == "manual":
        data_notes.append("distance_manual")
    if run.rpe_cr10 is None:
        data_notes.append("rpe_missing")
    data_notes.extend(f for f in run.flags if f in ("session_truncated", "transport_quality_low", "distance_non_monotonic"))
    data_notes.extend(f for f in delta.flags if f.startswith(("no_update:", "detraining_applied", "vdot_rate_limited")))

    return {
        "run_id": run.run_id,
        "algo_version": algo_version,
        "verdict": _verdict(analysis),
        "summary": {
            "distance_m": int(round(m.distance_m)),
            "duration_s": int(round(m.duration_s)),
            "elapsed_s": int(round(m.elapsed_s)),
            "avg_pace_sec_km": None if m.avg_pace_sec_km is None else int(round(m.avg_pace_sec_km)),
            "avg_hr": None if m.avg_hr is None else int(round(m.avg_hr)),
        },
        "segments": [
            {
                "idx": sg.idx, "label": sg.label, "zone": sg.zone.value,
                "planned_min": round(sg.planned_min, 2), "actual_min": round(sg.actual_min, 2),
                "planned_pace": int(round(sg.planned_pace_sec_km)),
                "tol": None if sg.tol is None else [sg.tol[0], sg.tol[1]],
                "actual_pace": None if sg.actual_pace_sec_km is None else int(round(sg.actual_pace_sec_km)),
                "pace_dev": None if sg.pace_dev is None else round(sg.pace_dev, 4),
                "completion": round(sg.completion, 3), "passed": sg.passed,
                "avg_hr": None if sg.avg_hr is None else int(round(sg.avg_hr)),
            }
            for sg in analysis.aligned
        ],
        "splits": [
            {
                "min": s.index + 1,
                "pace": None if s.pace_sec_km is None else int(round(s.pace_sec_km)),
                "hr": None if s.avg_hr is None else int(round(s.avg_hr)),
                "segment_idx": _segment_idx_for((s.start_s + s.end_s) / 2.0, analysis),
            }
            for s in analysis.splits
        ],
        "pauses": [
            {"start_active_s": int(round(active_position(p.start_s, analysis.pauses))),
             "duration_s": int(round(p.seconds)), "type": p.type}
            for p in analysis.pauses
        ],
        "chart_series": chart_series_json(analysis.chart_series),
        "km_splits": [
            {"index": s.index, "pace_sec_km": round(s.pace_sec_km, 1),
             "start_active_s": round(s.start_active_s, 1), "end_active_s": round(s.end_active_s, 1)}
            for s in analysis.km_splits
        ],
        "best_km_split": _best_km_split(run, analysis),
        "condition": _condition(analysis, cfg),
        "level": {
            "vdot_before": round(delta.vdot_before, 1),
            "vdot_after": round(delta.vdot_after, 1),
            "band": [round(delta.vdot_band_after[0], 1), round(delta.vdot_band_after[1], 1)],
            "changed": changed,
            "method": delta.passive_method,
            "race_equiv_before": _race_equiv(delta.vdot_before, cfg),
            "race_equiv_after": _race_equiv(delta.vdot_after, cfg),
        },
        "next": {
            "max_session_km": round(state_after.longest_30d_km * cfg.SESSION_DIST_CAP_RATIO, 2),
            "week_km": round(state_after.weekly_km_cur, 2),
            "week_sessions": week_sessions,
            "next_test_due": None if next_due is None else next_due.isoformat(),
            "days_to_test": None if next_due is None else (next_due - run_date).days,
        },
        "data_notes": data_notes,
        "rpe": {"value": run.rpe_cr10, "asked": run.rpe_cr10 is None},
    }


def build_state_json(state: RunnerState, as_of: date, *, algo_version: str, cfg: Config = DEFAULT_CONFIG) -> dict[str, Any]:
    """앱이 그대로 그리는 현재 상태: 존 표(페이스·심박), 등가 기록, 다음 테스트일 등."""
    zones = []
    for z, row in zone_table(state.vdot, state.hrmax, cfg).items():
        slow, fast = row["pace_sec_km"]
        hr = row["hr_bpm"]
        zones.append({
            "zone": z.value, "label": row["label"], "daniels": row["daniels"],
            "pace_sec_km": [int(round(slow)), int(round(fast))],
            "hr_bpm": None if hr is None else [hr[0], hr[1]],
        })
    return {
        "algo_version": algo_version,
        "as_of": as_of.isoformat(),
        "vdot": round(state.vdot, 1),
        "vdot_band": [round(state.vdot_band[0], 1), round(state.vdot_band[1], 1)],
        "vdot_calib": round(state.vdot_calib, 1),
        "tier": state.tier.value,
        "confidence": state.confidence.value,
        "flags": list(state.flags),
        "hrmax": state.hrmax,
        "hrmax_source": "observed" if state.hrmax_obs is not None else "predicted",
        "zones": zones,
        "race_equiv": {name: int(round(race_time_min(state.vdot, d, cfg) * 60.0))
                       for name, d in cfg.STATE_RACE_DISTANCES_M.items()},
        "cooper_vo2max": None if state.cooper_vo2max is None else round(state.cooper_vo2max, 1),
        "cs_pace_sec_km": None if not state.cs_mps else int(round(1000.0 / state.cs_mps)),
        "longest_30d_km": round(state.longest_30d_km, 2),
        "max_session_km": round(state.longest_30d_km * cfg.SESSION_DIST_CAP_RATIO, 2),
        "weekly_km_prev": round(state.weekly_km_prev, 2),
        "weekly_km_cur": round(state.weekly_km_cur, 2),
        "comfortable_km": round(state.comfortable_km, 2),
        "load": {
            "trimp_edwards_7d": round(state.load.trimp_edwards_7d, 1),
            "srpe_7d": round(state.load.srpe_7d, 1),
            "atl": round(state.load.atl, 2),
            "ctl": round(state.load.ctl, 2),
            "weekly_change_pct": None if state.load.weekly_change_pct is None else round(state.load.weekly_change_pct, 1),
        },
        "last_test_at": None if state.last_test_at is None else state.last_test_at.isoformat(),
        "next_test_due_at": None if state.next_test_due_at is None else state.next_test_due_at.isoformat(),
        "days_to_test": None if state.next_test_due_at is None else (state.next_test_due_at - as_of).days,
    }
