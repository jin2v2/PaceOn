"""사후 처리 워커가 호출하는 오케스트레이터. 계산 층(모듈 A~D) 출력을 저장 설계 v0.3의 B·C층 행으로 묶는다.

I/O는 없다. 워커가 로그를 읽어 넘기고, 반환된 행들을 자신의 트랜잭션에서 멱등 upsert 한다 (저장 설계 §7-2, §9-1(a)).
같은 입력이면 같은 행(snapshot_id 포함)이 나온다.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
from typing import Any, Iterable, Mapping, Sequence

from .config import DEFAULT_CONFIG, Config
from .post_run import apply_delta, apply_detraining, process_run
from .records import (
    ModelVersionRow,
    RunComplianceRow,
    RunConditionRow,
    RunMetricsRow,
    RunnerStateCurrentRow,
    RunnerStateSnapshotRow,
    RunRecordRow,
    RunReportRow,
    RunSegmentActualRow,
    UserStatsWeeklyRow,
    compliance_row,
    condition_row,
    current_row,
    metrics_row,
    model_version_row,
    report_row,
    run_record_row,
    segment_rows,
    snapshot_row,
)
from .report import build_run_report, build_state_json
from .schemas import Prescription, RunKind, RunRecord, RunnerState, StateDelta, TestInvalidError, UserProfile
from .state import INITIAL_TEST_KINDS, initial_tests_complete
from .stats import build_weekly_stats
from .test_model import init_state_from_tests, retest_from_12min
from .versioning import ALGO_VERSION


@dataclass(frozen=True)
class PostRunOutput:
    """러닝 1회 사후 처리의 전체 산출물. run.report.ready 페이로드는 ``report_ready_payload``."""

    run_id: str
    user_id: str
    algo_version: str
    delta: StateDelta
    state_after: RunnerState
    run_record: RunRecordRow
    segments_actual: tuple[RunSegmentActualRow, ...]
    compliance: RunComplianceRow | None
    condition: RunConditionRow
    metrics: RunMetricsRow
    snapshots: tuple[RunnerStateSnapshotRow, ...]   # detrain_adjust(있으면) + run_update
    current: RunnerStateCurrentRow
    report: RunReportRow


@dataclass(frozen=True)
class StateOutput:
    """모듈 A(초기화·재테스트)와 전체 재계산의 산출물."""

    state: RunnerState
    snapshot: RunnerStateSnapshotRow
    current: RunnerStateCurrentRow


@dataclass(frozen=True)
class RebuildOutput:
    initial: StateOutput
    run_outputs: tuple[PostRunOutput, ...]
    retests: tuple[StateOutput, ...]
    final: StateOutput


def _run_end(run: RunRecord) -> datetime:
    return run.started_at + timedelta(seconds=run.elapsed)


def _state_output(state: RunnerState, *, source_kind: str, source_run_id: str | None, as_of: datetime,
                  algo_version: str, cfg: Config) -> StateOutput:
    snap = snapshot_row(state, source_kind=source_kind, source_run_id=source_run_id, as_of=as_of,
                        algo_version=algo_version, cfg=cfg)
    cur = current_row(snap, build_state_json(state, as_of.date(), algo_version=algo_version, cfg=cfg), as_of)
    return StateOutput(state, snap, cur)


def process_run_full(state: RunnerState, run: RunRecord, prescription: Prescription | None,
                     prior_runs: Sequence[RunRecord] = (), cfg: Config = DEFAULT_CONFIG, *,
                     algo_version: str = ALGO_VERSION, processed_at: datetime | None = None) -> PostRunOutput:
    delta = process_run(state, run, prescription, prior_runs, cfg)
    state_after = apply_delta(state, delta, cfg)
    end = _run_end(run)

    snapshots: list[RunnerStateSnapshotRow] = []
    if delta.detrained_vdot is not None and state.last_run_at is not None:
        detrained, _ = apply_detraining(state, (run.started_date - state.last_run_at).days, run.started_date, cfg)
        snapshots.append(snapshot_row(detrained, source_kind="detrain_adjust", source_run_id=run.run_id,
                                      as_of=run.started_at, algo_version=algo_version, cfg=cfg))
    final = _state_output(state_after, source_kind="run_update", source_run_id=run.run_id, as_of=end,
                          algo_version=algo_version, cfg=cfg)
    snapshots.append(final.snapshot)

    report = build_run_report(run=run, analysis=delta.analysis, delta=delta, state_before=state, state_after=state_after,
                              prescription=prescription, all_runs=tuple(prior_runs) + (run,),
                              algo_version=algo_version, cfg=cfg)
    return PostRunOutput(
        run_id=run.run_id, user_id=run.user_id, algo_version=algo_version, delta=delta, state_after=state_after,
        run_record=run_record_row(run, delta.analysis, algo_version=algo_version, processed_at=processed_at),
        segments_actual=segment_rows(run.run_id, delta.analysis, algo_version=algo_version),
        compliance=compliance_row(run.run_id, delta.analysis, algo_version=algo_version, processed_at=processed_at),
        condition=condition_row(run.run_id, delta.analysis, algo_version=algo_version),
        metrics=metrics_row(run.run_id, delta.analysis, delta, algo_version=algo_version),
        snapshots=tuple(snapshots),
        current=final.current,
        report=report_row(run.run_id, report, algo_version=algo_version, ready_at=processed_at),
    )


def report_ready_payload(output: PostRunOutput) -> dict[str, Any]:
    """Kafka ``run.report.ready`` (저장 설계 §4)."""
    return {
        "run_id": output.run_id,
        "user_id": output.user_id,
        "algo_version": output.algo_version,
        "label": None if output.compliance is None else output.compliance.label,
    }


def initial_state_output(profile: UserProfile, tests: Sequence[RunRecord], cfg: Config = DEFAULT_CONFIG, *,
                         algo_version: str = ALGO_VERSION) -> StateOutput:
    ordered = sorted(tests, key=lambda r: (r.started_at, r.run_id))
    state = init_state_from_tests(profile, ordered, cfg)
    last = ordered[-1]
    return _state_output(state, source_kind="test_init", source_run_id=last.run_id, as_of=_run_end(last),
                         algo_version=algo_version, cfg=cfg)


def retest_output(state: RunnerState, run: RunRecord, recent_runs: Sequence[RunRecord], cfg: Config = DEFAULT_CONFIG, *,
                  algo_version: str = ALGO_VERSION) -> StateOutput:
    new_state = retest_from_12min(state, run, recent_runs, cfg)
    return _state_output(new_state, source_kind="retest", source_run_id=run.run_id, as_of=_run_end(run),
                         algo_version=algo_version, cfg=cfg)


def rebuild_outputs(user_id: str, as_of: date, profile: UserProfile, runs: Iterable[RunRecord],
                    prescriptions: Iterable[Prescription] = (), cfg: Config = DEFAULT_CONFIG, *,
                    algo_version: str = ALGO_VERSION) -> RebuildOutput:
    """전체 재계산(reprocess scope=user/all). 로그를 시간순 재생해 모든 B·C층 행을 다시 만든다.
    ``state.rebuild_state``와 같은 순서·규칙이며, 마지막에 ``source_kind=rebuild`` 스냅샷을 낸다."""
    log = sorted((r for r in runs if r.user_id == user_id and r.started_date <= as_of),
                 key=lambda r: (r.started_at, r.run_id))
    presc = {p.prescription_id: p for p in prescriptions if p.prescription_id is not None}

    tests: list[RunRecord] = []
    initial: StateOutput | None = None
    i = 0
    while i < len(log) and initial is None:
        r = log[i]
        i += 1
        if r.kind in INITIAL_TEST_KINDS:
            tests.append(r)
            if initial_tests_complete(tests, cfg):
                initial = initial_state_output(profile, log[:i], cfg, algo_version=algo_version)
    if initial is None:
        raise TestInvalidError(f"{user_id}: initial tests incomplete as of {as_of.isoformat()}")

    state = initial.state
    prior: list[RunRecord] = list(log[:i])
    run_outputs: list[PostRunOutput] = []
    retests: list[StateOutput] = []
    for r in log[i:]:
        if r.kind in (RunKind.RETEST_12MIN, RunKind.TEST_12MIN):
            out = retest_output(state, r, tuple(prior), cfg, algo_version=algo_version)
            retests.append(out)
            state = out.state
        else:
            out = process_run_full(state, r, presc.get(r.prescription_id) if r.prescription_id else None,
                                   tuple(prior), cfg, algo_version=algo_version)
            run_outputs.append(out)
            state = out.state_after
        prior.append(r)

    from .state import finalize_view  # 지연 import: state ↔ pipeline 순환 방지
    final_state = finalize_view(state, tuple(prior), as_of, cfg)
    final = _state_output(final_state, source_kind="rebuild", source_run_id=None,
                          as_of=datetime.combine(as_of, time.max.replace(microsecond=0)),
                          algo_version=algo_version, cfg=cfg)
    return RebuildOutput(initial, tuple(run_outputs), tuple(retests), final)


def weekly_stats_from_outputs(user_id: str, week_start: date, runs: Sequence[RunRecord],
                              outputs: Sequence[PostRunOutput], snapshots: Sequence[RunnerStateSnapshotRow],
                              hrmax: int, *, algo_version: str = ALGO_VERSION, cfg: Config = DEFAULT_CONFIG) -> UserStatsWeeklyRow:
    analyses = {o.run_id: o.delta.analysis for o in outputs}
    return build_weekly_stats(user_id, week_start, runs, analyses, snapshots, hrmax, algo_version=algo_version, cfg=cfg)


def model_version(cfg: Config = DEFAULT_CONFIG, *, algo_version: str = ALGO_VERSION,
                  active_from: datetime | None = None, notes: str = "") -> ModelVersionRow:
    return model_version_row(cfg, algo_version=algo_version, active_from=active_from, notes=notes)
