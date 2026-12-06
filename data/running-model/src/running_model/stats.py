"""저장 설계 v0.3 §2.8 ``user_stats_weekly`` — 사용자 × 주(월~일, 사용자 로컬) 집계. 순수 함수."""

from __future__ import annotations

import statistics
from collections import Counter, defaultdict
from datetime import date, timedelta
from typing import Mapping, Sequence

from .config import DEFAULT_CONFIG, Config
from .core.zones import zone_for_pct_hrmax
from .metrics import longest_30d_km, srpe_load
from .records import RunnerStateSnapshotRow, UserStatsWeeklyRow
from .schemas import Quality, RunAnalysis, RunKind, RunRecord
from .versioning import ALGO_VERSION

TEST_MARKER_KINDS = (RunKind.RETEST_12MIN, RunKind.TEST_12MIN)


def build_weekly_stats(user_id: str, week_start: date, runs: Sequence[RunRecord],
                       analyses: Mapping[str, RunAnalysis], snapshots: Sequence[RunnerStateSnapshotRow],
                       hrmax: int, *, algo_version: str = ALGO_VERSION, cfg: Config = DEFAULT_CONFIG) -> UserStatsWeeklyRow:
    """``analyses``: run_id → RunAnalysis (그 주 러닝만 있으면 된다). ``snapshots``: 사용자의 상태 스냅샷(정렬 무관)."""
    week_end = week_start + timedelta(days=6)
    week_runs = [r for r in runs if week_start <= r.started_date <= week_end]

    zone_minutes: dict[str, float] = defaultdict(float)
    compliance_counts: Counter[str] = Counter()
    condition_counts: Counter[str] = Counter()
    easy_paces: list[float] = []
    lo, hi = cfg.EASY_HR_BAND
    for r in week_runs:
        a = analyses.get(r.run_id)
        if a is None:
            continue
        if a.aligned:
            for sg in a.aligned:
                zone_minutes[sg.zone.value] += sg.actual_min
        elif a.metrics.hr_quality == Quality.OK:
            for s in a.splits:
                if s.avg_hr is not None:
                    zone_minutes[zone_for_pct_hrmax(s.avg_hr / hrmax, cfg).value] += cfg.SPLIT_SEC / 60.0
        if a.compliance is not None:
            compliance_counts[a.compliance.label] += 1
        if a.condition.label is not None:
            condition_counts[a.condition.label] += 1
        if a.metrics.hr_quality == Quality.OK:
            for s in a.steady_splits:
                if s.avg_hr is not None and s.pace_sec_km is not None and lo <= s.avg_hr / hrmax <= hi:
                    easy_paces.append(s.pace_sec_km)

    total_zone = sum(zone_minutes.values())
    zone_share = {z: round(m / total_zone, 3) for z, m in sorted(zone_minutes.items())} if total_zone > 0 else {}
    judged = sum(compliance_counts.values())
    on_plan_labels = {cfg.COMPLIANCE_LABELS[0][1], cfg.COMPLIANCE_LABELS[1][1]}
    compliance_rate = (sum(n for lbl, n in compliance_counts.items() if lbl in on_plan_labels) / judged) if judged else None

    ordered = sorted(snapshots, key=lambda s: s.as_of)
    end_snap = next((s for s in reversed(ordered) if s.as_of.date() <= week_end), None)
    prev_snap = next((s for s in reversed(ordered) if s.as_of.date() < week_start), None)
    vdot_end = end_snap.vdot if end_snap else None
    vdot_delta = (vdot_end - prev_snap.vdot) if (end_snap and prev_snap) else None

    return UserStatsWeeklyRow(
        user_id=user_id, week_start=week_start, algo_version=algo_version,
        sessions=len(week_runs),
        distance_km=round(sum(r.distance_m for r in week_runs) / 1000.0, 2),
        duration_min=int(round(sum(r.duration_s for r in week_runs) / 60.0)),
        zone_time_share=zone_share,
        compliance_rate=None if compliance_rate is None else round(compliance_rate, 3),
        compliance_counts=dict(compliance_counts),
        condition_counts=dict(condition_counts),
        vdot_week_end=None if vdot_end is None else round(vdot_end, 1),
        vdot_delta=None if vdot_delta is None else round(vdot_delta, 1),
        pace_at_easy_hr_sec_km=int(round(statistics.median(easy_paces))) if easy_paces else None,
        longest_30d_km_week_end=round(longest_30d_km(runs, week_end, cfg), 2),
        retest_in_week=any(r.kind in TEST_MARKER_KINDS for r in week_runs),
        srpe_load_sum=round(sum(srpe_load(r) for r in week_runs), 1),
    )
