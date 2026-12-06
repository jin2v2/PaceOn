"""저장 설계 v0.3 §2의 B·C층(+처방 A층) 행 매핑. 계산 층 출력 → 테이블 행 dict.

- 컬럼 이름·정밀도는 ``sql/schema.sql``과 1:1 (tests/test_records.py가 DDL과 대조한다).
- B·C층 행은 ``(run_id, algo_version)`` 또는 ``(user_id, as_of)`` 멱등 upsert 키를 가진다 (§7-2).
- ``snapshot_id``는 (user_id, source_kind, source_run_id, algo_version, as_of)의 uuid5로 결정적이다.
- 반올림은 여기서만(DDL numeric 정밀도). 내부 값은 float.
"""

from __future__ import annotations

import dataclasses
import uuid
from dataclasses import dataclass
from datetime import date, datetime
from typing import Any, Mapping, Sequence

from .config import DEFAULT_CONFIG, Config
from .metrics import srpe_load
from .schemas import (
    Prescription,
    Quality,
    RunAnalysis,
    RunRecord,
    RunnerState,
    StateDelta,
)
from .versioning import ALGO_VERSION, config_hash, config_json

SNAPSHOT_NAMESPACE = uuid.UUID("6f2a2b1e-7c0e-5b7a-9a4c-2f1d9e3b8c01")


def _r(value: float | None, ndigits: int) -> float | None:
    return None if value is None else round(float(value), ndigits)


def _i(value: float | None) -> int | None:
    return None if value is None else int(round(float(value)))


def _quality(q: Quality) -> str:
    """DDL check: hr_quality ∈ ok/low/none, gps_quality ∈ ok/low."""
    return "low" if q == Quality.LOW else ("none" if q == Quality.NONE else "ok")


class Row:
    """to_row(): DDL 컬럼 이름 → 값. date/datetime/tuple은 그대로(드라이버가 처리). JSON이 필요하면 json_ready()."""

    def to_row(self) -> dict[str, Any]:
        return {f.name: getattr(self, f.name) for f in dataclasses.fields(self)}  # type: ignore[arg-type]


def json_ready(value: Any) -> Any:
    if isinstance(value, dict):
        return {k: json_ready(v) for k, v in value.items()}
    if isinstance(value, (list, tuple)):
        return [json_ready(v) for v in value]
    if isinstance(value, (datetime, date)):
        return value.isoformat()
    if hasattr(value, "value") and isinstance(getattr(value, "value"), str):  # StrEnum
        return value.value
    return value


# ---------------------------------------------------------------- A층: prescriptions

@dataclass(frozen=True)
class PrescriptionRow(Row):
    prescription_id: str
    user_id: str
    zone: str
    available_min: int
    built_zone: str
    total_min: float
    dist_km: float
    capped: bool
    flags: tuple[str, ...]
    state_snapshot: Mapping[str, Any]
    algo_version: str
    config_hash: str
    created_at: datetime | None
    started: bool


@dataclass(frozen=True)
class PrescriptionSegmentRow(Row):
    prescription_id: str
    segment_idx: int
    label: str
    minutes: float
    pace_sec_km: int
    pct_vdot: float
    hr_bpm: int | None


def prescription_rows(p: Prescription, *, algo_version: str | None = None, config_hash_value: str | None = None,
                      cfg: Config = DEFAULT_CONFIG) -> tuple[PrescriptionRow, tuple[PrescriptionSegmentRow, ...]]:
    if p.prescription_id is None:
        raise ValueError("prescription_id is required to persist a prescription")
    row = PrescriptionRow(
        prescription_id=p.prescription_id, user_id=p.user_id, zone=p.requested_zone.value, available_min=int(round(p.available_min)),
        built_zone=p.zone.value, total_min=_r(p.total_min, 1) or 0.0, dist_km=_r(p.dist_km, 2) or 0.0, capped=p.capped,
        flags=tuple(p.flags), state_snapshot=dict(p.state_snapshot),
        algo_version=algo_version or p.algo_version or ALGO_VERSION,
        config_hash=config_hash_value or p.config_hash or config_hash(cfg),
        created_at=p.created_at, started=False,
    )
    segs = tuple(
        PrescriptionSegmentRow(p.prescription_id, i, s.label, _r(s.minutes, 2) or 0.0, _i(s.pace_sec_km) or 0,
                               _r(s.pct_vdot, 3) or 0.0, s.hr_bpm)
        for i, s in enumerate(p.segments)
    )
    return row, segs


# ---------------------------------------------------------------- B층: run_*

@dataclass(frozen=True)
class RunRecordRow(Row):
    run_id: str
    algo_version: str
    session_start_ms: int | None
    session_end_ms: int | None
    elapsed_s: int
    duration_s: int
    distance_m: float
    avg_pace_sec_km: int | None
    avg_hr: int | None
    max_hr: int | None
    pre_run_hr: int | None
    pause_count_user: int
    pause_count_auto: int
    pause_total_s: int
    hr_quality: str
    gps_quality: str
    flags: tuple[str, ...]
    processed_at: datetime | None


@dataclass(frozen=True)
class RunSegmentActualRow(Row):
    run_id: str
    algo_version: str
    segment_idx: int
    label: str
    planned_min: float
    actual_min: float
    planned_pace_sec_km: int
    actual_pace_sec_km: int | None
    pace_dev: float | None
    completion: float
    avg_hr: int | None
    user_pauses: int
    passed: bool | None
    alignment: str


@dataclass(frozen=True)
class RunComplianceRow(Row):
    run_id: str
    algo_version: str
    score: float
    label: str
    main_completion: float
    direction_tags: tuple[str, ...]
    alignment: str
    rpe_used: int | None
    processed_at: datetime | None


@dataclass(frozen=True)
class RunConditionRow(Row):
    run_id: str
    algo_version: str
    hr_cost_ratio: float | None
    decoupling_pct: float | None
    label: str | None
    excluded_from_vdot: bool
    reason: str | None


@dataclass(frozen=True)
class RunMetricsRow(Row):
    run_id: str
    algo_version: str
    srpe_load: float | None
    trimp_edwards: float | None
    vdot_passive: float | None
    vdot_method: str | None
    steady_split_count: int


def run_record_row(run: RunRecord, analysis: RunAnalysis, *, algo_version: str = ALGO_VERSION,
                   processed_at: datetime | None = None) -> RunRecordRow:
    m = analysis.metrics
    return RunRecordRow(
        run_id=run.run_id, algo_version=algo_version,
        session_start_ms=run.session_start_ms, session_end_ms=run.session_end_ms,
        elapsed_s=_i(m.elapsed_s) or 0, duration_s=_i(m.duration_s) or 0, distance_m=_r(m.distance_m, 1) or 0.0,
        avg_pace_sec_km=_i(m.avg_pace_sec_km), avg_hr=_i(m.avg_hr), max_hr=m.peak_hr_sustained, pre_run_hr=_i(m.pre_run_hr),
        pause_count_user=m.pause_count_user, pause_count_auto=m.pause_count_auto, pause_total_s=_i(m.pause_total_s) or 0,
        hr_quality=_quality(m.hr_quality), gps_quality="low" if m.gps_quality == Quality.LOW else "ok",
        flags=tuple(run.flags), processed_at=processed_at,
    )


def segment_rows(run_id: str, analysis: RunAnalysis, *, algo_version: str = ALGO_VERSION) -> tuple[RunSegmentActualRow, ...]:
    return tuple(
        RunSegmentActualRow(
            run_id=run_id, algo_version=algo_version, segment_idx=sg.idx, label=sg.label,
            planned_min=_r(sg.planned_min, 2) or 0.0, actual_min=_r(sg.actual_min, 2) or 0.0,
            planned_pace_sec_km=_i(sg.planned_pace_sec_km) or 0, actual_pace_sec_km=_i(sg.actual_pace_sec_km),
            pace_dev=_r(sg.pace_dev, 4), completion=_r(sg.completion, 3) or 0.0, avg_hr=_i(sg.avg_hr),
            user_pauses=sg.user_pauses, passed=sg.passed, alignment=analysis.alignment or "planned",
        )
        for sg in analysis.aligned
    )


def compliance_row(run_id: str, analysis: RunAnalysis, *, algo_version: str = ALGO_VERSION,
                   processed_at: datetime | None = None) -> RunComplianceRow | None:
    c = analysis.compliance
    if c is None:
        return None
    return RunComplianceRow(
        run_id=run_id, algo_version=algo_version, score=_r(c.score, 1) or 0.0, label=c.label,
        main_completion=_r(c.main_completion, 3) or 0.0, direction_tags=tuple(c.direction_tags),
        alignment=c.alignment, rpe_used=_i(c.rpe_used), processed_at=processed_at,
    )


def condition_row(run_id: str, analysis: RunAnalysis, *, algo_version: str = ALGO_VERSION) -> RunConditionRow:
    c = analysis.condition
    return RunConditionRow(
        run_id=run_id, algo_version=algo_version, hr_cost_ratio=_r(c.hr_cost_ratio, 3),
        decoupling_pct=_r(c.decoupling_pct, 2), label=c.label, excluded_from_vdot=c.excluded_from_vdot, reason=c.reason,
    )


def metrics_row(run_id: str, analysis: RunAnalysis, delta: StateDelta, *, algo_version: str = ALGO_VERSION) -> RunMetricsRow:
    m = analysis.metrics
    return RunMetricsRow(
        run_id=run_id, algo_version=algo_version, srpe_load=_r(m.srpe_load, 1), trimp_edwards=_r(m.trimp_edwards, 1),
        vdot_passive=_r(delta.vdot_passive, 1), vdot_method=delta.passive_method,
        steady_split_count=len(analysis.steady_splits),
    )


# ---------------------------------------------------------------- B층: runner_state_snapshots · C층: current

SOURCE_KINDS = ("test_init", "run_update", "retest", "detrain_adjust", "rebuild")


def snapshot_id_for(user_id: str, source_kind: str, source_run_id: str | None, algo_version: str, as_of: datetime) -> str:
    key = f"paceon:{user_id}:{source_kind}:{source_run_id or '-'}:{algo_version}:{as_of.isoformat()}"
    return str(uuid.uuid5(SNAPSHOT_NAMESPACE, key))


@dataclass(frozen=True)
class RunnerStateSnapshotRow(Row):
    snapshot_id: str
    user_id: str
    as_of: datetime
    source_run_id: str | None
    source_kind: str
    algo_version: str
    config_hash: str
    vdot: float
    vdot_band_lo: float
    vdot_band_hi: float
    vdot_calib: float
    hr_vo2_a: float | None
    hr_vo2_b: float | None
    hrmax_obs: int | None
    hrmax_pred: float
    cs_mps: float | None
    d_prime_m: float | None
    longest_30d_km: float
    weekly_km_prev: float
    weekly_km_cur: float
    comfortable_km: float
    atl: float | None
    ctl: float | None
    tier: str
    confidence: str
    flags: tuple[str, ...]
    last_test_at: date | None
    next_test_due_at: date | None


@dataclass(frozen=True)
class RunnerStateCurrentRow(Row):
    user_id: str
    snapshot_id: str
    state_json: Mapping[str, Any]
    updated_at: datetime


@dataclass(frozen=True)
class RunReportRow(Row):
    run_id: str
    algo_version: str
    report_json: Mapping[str, Any]
    ready_at: datetime | None


@dataclass(frozen=True)
class ModelVersionRow(Row):
    algo_version: str
    config_hash: str
    config_json: Mapping[str, Any]
    active_from: datetime | None
    notes: str


@dataclass(frozen=True)
class UserStatsWeeklyRow(Row):
    user_id: str
    week_start: date
    algo_version: str
    sessions: int
    distance_km: float
    duration_min: int
    zone_time_share: Mapping[str, float]
    compliance_rate: float | None
    compliance_counts: Mapping[str, int]
    condition_counts: Mapping[str, int]
    vdot_week_end: float | None
    vdot_delta: float | None
    pace_at_easy_hr_sec_km: int | None
    longest_30d_km_week_end: float
    retest_in_week: bool
    srpe_load_sum: float


def snapshot_row(state: RunnerState, *, source_kind: str, source_run_id: str | None, as_of: datetime,
                 algo_version: str = ALGO_VERSION, cfg: Config = DEFAULT_CONFIG) -> RunnerStateSnapshotRow:
    if source_kind not in SOURCE_KINDS:
        raise ValueError(f"unknown source_kind {source_kind!r}")
    b = state.hr_vo2_baseline
    return RunnerStateSnapshotRow(
        snapshot_id=snapshot_id_for(state.user_id, source_kind, source_run_id, algo_version, as_of),
        user_id=state.user_id, as_of=as_of, source_run_id=source_run_id, source_kind=source_kind,
        algo_version=algo_version, config_hash=config_hash(cfg),
        vdot=_r(state.vdot, 1) or 0.0, vdot_band_lo=_r(state.vdot_band[0], 1) or 0.0, vdot_band_hi=_r(state.vdot_band[1], 1) or 0.0,
        vdot_calib=_r(state.vdot_calib, 1) or 0.0,
        hr_vo2_a=_r(b.a, 4) if b else None, hr_vo2_b=_r(b.b, 4) if b else None,
        hrmax_obs=state.hrmax_obs, hrmax_pred=_r(state.hrmax_pred, 1) or 0.0,
        cs_mps=_r(state.cs_mps, 3), d_prime_m=_r(state.d_prime_m, 1),
        longest_30d_km=_r(state.longest_30d_km, 2) or 0.0, weekly_km_prev=_r(state.weekly_km_prev, 2) or 0.0,
        weekly_km_cur=_r(state.weekly_km_cur, 2) or 0.0, comfortable_km=_r(state.comfortable_km, 2) or 0.0,
        atl=_r(state.load.atl, 2), ctl=_r(state.load.ctl, 2), tier=state.tier.value, confidence=state.confidence.value,
        flags=tuple(state.flags), last_test_at=state.last_test_at, next_test_due_at=state.next_test_due_at,
    )


def current_row(snapshot: RunnerStateSnapshotRow, state_json: Mapping[str, Any], updated_at: datetime) -> RunnerStateCurrentRow:
    return RunnerStateCurrentRow(snapshot.user_id, snapshot.snapshot_id, dict(state_json), updated_at)


def report_row(run_id: str, report_json: Mapping[str, Any], *, algo_version: str = ALGO_VERSION,
               ready_at: datetime | None = None) -> RunReportRow:
    return RunReportRow(run_id, algo_version, dict(report_json), ready_at)


def model_version_row(cfg: Config = DEFAULT_CONFIG, *, algo_version: str = ALGO_VERSION,
                      active_from: datetime | None = None, notes: str = "") -> ModelVersionRow:
    return ModelVersionRow(algo_version, config_hash(cfg), config_json(cfg), active_from, notes)
