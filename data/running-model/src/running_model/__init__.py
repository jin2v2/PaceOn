"""러닝 앱 계산 층 (스펙 v0.2): 워치 어댑터 · 초기 테스트(A) · 심박존(B) · 세션 빌더(C) · 사후 처리(D) · 상태 재구성,
그리고 저장 설계 v0.3의 B·C층 행 매핑(pipeline/records/report/stats).

추천/제안 층, 장기 타겟, UI 문구는 범위 밖이다 (§0-1). 모든 함수는 순수 함수이며 I/O를 하지 않는다.
"""

from .adapter_watch import SessionMeta, adapt_watch_stream
from .adapter_run_raw import RawBatchAdapterError, adapt_run_raw_batches, adapt_run_raw_messages, unpack_run_raw_batches
from .compliance import align_segments, judge_compliance
from .condition import assess_condition
from .config import DEFAULT_CONFIG, EVIDENCE, Config
from .pipeline import (
    PostRunOutput,
    RebuildOutput,
    StateOutput,
    initial_state_output,
    process_run_full,
    rebuild_outputs,
    report_ready_payload,
    retest_output,
    weekly_stats_from_outputs,
)
from .post_run import analyze_run, apply_delta, process_run
from .schemas import (
    AdapterError,
    AlignedSegment,
    ComplianceResult,
    ConditionResult,
    Confidence,
    Device,
    HrVo2Baseline,
    Load,
    Pause,
    PhoneEvent,
    Prescription,
    Quality,
    RunAnalysis,
    RunKind,
    RunRecord,
    RunnerState,
    Sample,
    Segment,
    StateDelta,
    TestInvalidError,
    Tier,
    UserProfile,
    Zone,
)
from .session_builder import build_session
from .state import rebuild_state
from .test_model import init_state_from_tests, retest_from_12min
from .versioning import ALGO_VERSION, config_hash, config_json

__all__ = [
    "ALGO_VERSION", "Config", "DEFAULT_CONFIG", "EVIDENCE", "config_hash", "config_json",
    "AdapterError", "AlignedSegment", "ComplianceResult", "ConditionResult", "Confidence", "Device", "HrVo2Baseline",
    "Load", "Pause", "PhoneEvent", "Prescription", "Quality", "RunAnalysis", "RunKind", "RunRecord", "RunnerState",
    "Sample", "Segment", "StateDelta", "TestInvalidError", "Tier", "UserProfile", "Zone",
    "SessionMeta", "adapt_watch_stream", "RawBatchAdapterError", "unpack_run_raw_batches",
    "adapt_run_raw_messages", "adapt_run_raw_batches",
    "init_state_from_tests", "retest_from_12min", "build_session",
    "align_segments", "judge_compliance", "assess_condition",
    "analyze_run", "process_run", "apply_delta", "rebuild_state",
    "PostRunOutput", "RebuildOutput", "StateOutput", "process_run_full", "initial_state_output", "retest_output",
    "rebuild_outputs", "report_ready_payload", "weekly_stats_from_outputs",
]
