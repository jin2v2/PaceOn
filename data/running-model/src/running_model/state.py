"""``rebuild_state`` — 원본 로그(프로필·러닝·처방)를 시간순으로 재생해 RunnerState를 만든다 (§0-4, §11).

진실 원천은 로그다. 이 함수는 I/O를 하지 않는다. 로그를 읽어 넘기는 일은 바깥(서비스 층)이 한다.
규칙이 바뀌면 같은 로그로 전체를 다시 계산할 수 있다. B·C층 행까지 필요하면 ``pipeline.rebuild_outputs``.
"""

from __future__ import annotations

from datetime import date
from typing import Iterable, Sequence

from .config import DEFAULT_CONFIG, Config
from .metrics import comfortable_km, derive_load, longest_30d_km, weekly_km
from .post_run import apply_delta, apply_detraining, process_run
from .schemas import Prescription, RunKind, RunRecord, RunnerState, TestInvalidError, UserProfile
from .test_model import init_state_from_tests, retest_from_12min

INITIAL_TEST_KINDS = (RunKind.TEST_EASY20, RunKind.TEST_6MIN, RunKind.TEST_12MIN)


def initial_tests_complete(tests: Sequence[RunRecord], cfg: Config = DEFAULT_CONFIG) -> bool:
    """R1·R2·R3가 모두 모였는지 확인한다. 기록 유효성은 모듈 A에서 검증한다."""
    kinds = {RunKind(r.kind) for r in tests}
    return all(kind in kinds for kind in INITIAL_TEST_KINDS)


def finalize_view(state: RunnerState, all_runs: Sequence[RunRecord], as_of: date,
                  cfg: Config = DEFAULT_CONFIG) -> RunnerState:
    """as_of 기준 뷰 정리: 공백 조정, 창 밖으로 나간 러닝 반영, 재테스트 기한 플래그."""
    flags = list(state.flags)
    if state.last_run_at is not None:
        gap = (as_of - state.last_run_at).days
        if gap >= cfg.DETRAIN_START_D:
            state, detrain_flags = apply_detraining(state, gap, as_of, cfg)
            flags.extend(detrain_flags)
    prev_km, cur_km = weekly_km(all_runs, as_of)
    if state.next_test_due_at is not None and as_of >= state.next_test_due_at:
        flags.append("retest_due")
    if state.last_test_at is not None and (as_of - state.last_test_at).days >= cfg.RETEST_MAX_GAP_D:
        flags.append("retest_overdue")
    return state.replace(
        longest_30d_km=longest_30d_km(all_runs, as_of, cfg),
        weekly_km_prev=prev_km,
        weekly_km_cur=cur_km,
        comfortable_km=comfortable_km(all_runs, as_of, state.comfortable_km, cfg),
        load=derive_load(all_runs, as_of, state.hrmax, cfg),
        flags=tuple(dict.fromkeys(flags)),
    )


def rebuild_state(user_id: str, as_of: date, profile: UserProfile, runs: Iterable[RunRecord],
                  prescriptions: Iterable[Prescription] = (), cfg: Config = DEFAULT_CONFIG) -> RunnerState:
    log = sorted((r for r in runs if r.user_id == user_id and r.started_date <= as_of),
                 key=lambda r: (r.started_at, r.run_id))
    presc = {p.prescription_id: p for p in prescriptions if p.prescription_id is not None}

    # 1) 초기 테스트 세트가 완성되는 시점까지 수집
    state: RunnerState | None = None
    tests: list[RunRecord] = []
    i = 0
    while i < len(log) and state is None:
        r = log[i]
        i += 1
        if r.kind in INITIAL_TEST_KINDS:
            tests.append(r)
            if initial_tests_complete(tests, cfg):
                state = init_state_from_tests(profile, log[:i], cfg, as_of=r.started_date)
    if state is None:
        raise TestInvalidError(f"{user_id}: initial tests incomplete as of {as_of.isoformat()}")

    # 2) 이후 로그 재생
    prior: list[RunRecord] = list(log[:i])
    for r in log[i:]:
        if r.kind in (RunKind.RETEST_12MIN, RunKind.TEST_12MIN):
            state = retest_from_12min(state, r, tuple(prior), cfg)
        else:
            prescription = presc.get(r.prescription_id) if r.prescription_id else None
            state = apply_delta(state, process_run(state, r, prescription, tuple(prior), cfg), cfg)
        prior.append(r)

    # 3) as_of 기준 뷰 정리
    return finalize_view(state, tuple(prior), as_of, cfg)
