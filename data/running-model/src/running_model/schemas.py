"""§2 데이터 정의 · §3 러너 상태 · 모듈 출력 스키마 (스펙 v0.2). 전부 불변 dataclass.

시간 단위는 내부적으로 초(s)·미터(m)·m/min(속도), 페이스는 초/km (§11).
시간축은 둘이다: ``t_s`` = 세션 시작(첫 ACTIVE) 기준 벽시계 초, ``t_active_s`` = 일시정지를 뺀 활동 시간(§2.5).
스플릿·세그먼트 정렬·판정은 활동 시간축을 쓴다. 반올림은 출력 직전에만 한다.
"""

from __future__ import annotations

from dataclasses import dataclass, field, replace
from datetime import date, datetime
from enum import StrEnum
from typing import Any, Mapping


class RunKind(StrEnum):
    TEST_EASY20 = "test_easy20"
    TEST_6MIN = "test_6min"
    TEST_12MIN = "test_12min"
    DAILY = "daily"
    RETEST_12MIN = "retest_12min"


class Zone(StrEnum):
    Z1 = "Z1"
    Z2 = "Z2"
    Z3 = "Z3"
    Z4 = "Z4"
    Z5 = "Z5"


QUALITY_ZONES = (Zone.Z4, Zone.Z5)
MAIN_LABELS = ("E", "M", "T", "I")


class Confidence(StrEnum):
    HIGH = "high"
    MEDIUM = "medium"
    LOW = "low"


class Tier(StrEnum):
    BEGINNER = "beginner"
    INTERMEDIATE = "intermediate"
    ADVANCED = "advanced"


class Quality(StrEnum):
    OK = "ok"
    LOW = "low"
    NONE = "none"      # 해당 센서 데이터 자체가 없음 (폰 단독 등)
    MANUAL = "manual"  # 트레드밀 수동 거리 입력 → GPS 필터 미적용


class TestInvalidError(ValueError):
    """테스트 러닝이 계산 불가능한 상태(미완주·일시정지 포함 등). 해당 회차 재측정 필요."""

    def __init__(self, message: str, *, reason_code: str = "INVALID_TEST_REQUIRES_RETRY"):
        super().__init__(message)
        self.reason_code = reason_code


class AdapterError(ValueError):
    """워치 스트림에서 RunRecord를 만들 수 없음 (ACTIVE 샘플 없음 등)."""


# ---------------------------------------------------------------- §2.1 입력

@dataclass(frozen=True)
class UserProfile:
    user_id: str
    age: float
    height_cm: float
    weight_kg: float
    created_at: date | None = None


@dataclass(frozen=True)
class Sample:
    """정규 샘플(§2.2). ``dist_m``는 누적 거리. ``hr``는 없을 수 있고, 어댑터가 무효 판정한 값은 None이다.

    ``t_active_s``가 None이면 ``quality.normalize_samples``가 t_s와 pauses에서 채운다.
    ``dist_stale``: 이 샘플의 거리 객체가 직전 메시지의 복사본(같은 ``calculatedAt``)이어서 위치 관측이 아님.
    ``quality.clean_gps``가 위치 샘플 사이를 보간해 ``dist_m``·``speed_mps``를 채운다 [H, 스펙 외].
    """

    t_s: float
    dist_m: float
    hr: int | None = None
    t_active_s: float | None = None
    speed_mps: float | None = None
    hr_stale: bool = False
    dist_stale: bool = False


@dataclass(frozen=True)
class Pause:
    """일시정지 구간(벽시계 축, 세션 시작 기준 초). ``type``: user(수동) | auto(자동/정지 감지)."""

    start_s: float
    end_s: float
    type: str = "auto"

    @property
    def seconds(self) -> float:
        return max(0.0, self.end_s - self.start_s)


@dataclass(frozen=True)
class PhoneEvent:
    """폰 앱이 기록한 구간 전환·사용자 행동 (§2.1). 시각은 활동 시간축."""

    type: str  # segment_start / segment_end / user_skip_segment / user_end_early / app_background / app_foreground
    t_active_s: float
    idx: int | None = None
    payload: Mapping[str, Any] | None = None


@dataclass(frozen=True)
class Device:
    model: str | None = None
    hr_sensor: str | None = None       # wrist | chest | none
    distance_source: str = "gps"       # gps | steps | manual. "gps" = 워치 DISTANCE_TOTAL(GPS+걸음 융합) 원값, 재계산 안 함 (§2.1)


@dataclass(frozen=True)
class RunRecord:
    """원본 로그(§2.2). 어댑터(§2.5)가 워치 스트림 + 폰 이벤트에서 만들며 생성 후 수정하지 않는다.

    ``started_at``은 사용자 로컬 시각(naive). 어댑터가 ``session_start_ms``(UTC)와 ``tz_offset_min``으로 만든다.
    주간 집계·날짜 로직은 전부 이 로컬 시각을 쓴다 (§12 "주 경계: 사용자 시간대").
    ``effort_start_s``: 6분/12분 테스트에서 최대 노력 타이머가 시작된 벽시계 초(앱 타이머). 기본 0 = 기록 전체가 노력 구간.
    """

    run_id: str
    user_id: str
    kind: RunKind
    started_at: datetime
    duration_s: float                       # ACTIVE 합(일시정지 제외). 모델이 쓰는 시간
    distance_m: float
    samples: tuple[Sample, ...] = ()
    pauses: tuple[Pause, ...] = ()
    rpe_cr10: float | None = None
    prescription_id: str | None = None
    effort_start_s: float = 0.0
    session_start_ms: int | None = None
    session_end_ms: int | None = None
    tz_offset_min: int = 0
    elapsed_s: float | None = None          # 벽시계(일시정지 포함). None이면 duration + pauses
    events: tuple[PhoneEvent, ...] = ()
    pre_run_hr: float | None = None
    device: Device = field(default_factory=Device)
    hr_quality: Quality | None = None       # 어댑터 판정. None이면 quality.clean_hr 결과 사용
    flags: tuple[str, ...] = ()             # 어댑터 플래그 (session_truncated 등)

    @property
    def started_date(self) -> date:
        return self.started_at.date()

    @property
    def distance_source(self) -> str:
        return self.device.distance_source

    @property
    def elapsed(self) -> float:
        if self.elapsed_s is not None:
            return self.elapsed_s
        return self.duration_s + sum(p.seconds for p in self.pauses)


# ---------------------------------------------------------------- 모듈 C 출력

@dataclass(frozen=True)
class Segment:
    label: str            # WU / E / M / T / I / jog / CD
    minutes: float
    pace_sec_km: float
    pct_vdot: float
    hr_bpm: int | None    # hrmax 없으면 None (C10)

    @property
    def speed_mpm(self) -> float:
        return 60000.0 / self.pace_sec_km

    @property
    def distance_m(self) -> float:
        return self.minutes * self.speed_mpm


@dataclass(frozen=True)
class Prescription:
    prescription_id: str | None
    user_id: str
    created_at: datetime | None
    requested_zone: Zone             # 사용자가 고른 존 (저장: prescriptions.zone)
    zone: Zone                       # 실제로 빌드된 존 (저장: prescriptions.built_zone)
    available_min: float
    state_snapshot: Mapping[str, Any]
    segments: tuple[Segment, ...]
    total_min: float
    dist_km: float
    avg_pace_sec_km: float | None
    capped: bool
    flags: tuple[str, ...]
    confidence: Confidence
    algo_version: str | None = None
    config_hash: str | None = None

    @property
    def main_segments(self) -> tuple[Segment, ...]:
        return tuple(s for s in self.segments if s.label in MAIN_LABELS)


# ---------------------------------------------------------------- §3 상태

@dataclass(frozen=True)
class HrVo2Baseline:
    """테스트 시점 2점 직선 VO2 = a + b·HR (§4.3-⑤). 앵커는 재테스트 재고정용으로 보존."""

    a: float
    b: float
    hrmax_at_calib: int
    anchor_high: tuple[float, float]  # (hr, vo2) 12분 최대 노력
    anchor_low: tuple[float, float]   # (hr, vo2) 편한 러닝 / 최근 30일 steady 중앙값

    def vo2(self, hr: float) -> float:
        return self.a + self.b * hr

    def hr_for_vo2(self, vo2: float) -> float:
        return (vo2 - self.a) / self.b


@dataclass(frozen=True)
class Load:
    trimp_edwards_7d: float = 0.0
    srpe_7d: float = 0.0
    atl: float = 0.0
    ctl: float = 0.0
    weekly_change_pct: float | None = None  # sRPE 기준. 지난주 부하 0이면 None


@dataclass(frozen=True)
class VdotChange:
    """§7.5 14일 누적 변화 상한 계산용 원장. 재테스트·공백 조정은 기록하지 않는다."""

    at: date
    delta: float


@dataclass(frozen=True)
class RunnerState:
    """로그에서 언제든 재계산 가능한 파생 뷰 (§0-4). ``state.rebuild_state`` 참고."""

    user_id: str
    vdot: float
    vdot_band: tuple[float, float]
    vdot_calib: float
    hrmax_pred: float
    hrmax: int
    hrmax_obs: int | None = None
    hr_vo2_baseline: HrVo2Baseline | None = None
    cs_mps: float | None = None
    d_prime_m: float | None = None       # 참고용. 처방에 사용 금지 (§4.3-②)
    cooper_vo2max: float | None = None   # 표시용. VDOT와 비교 금지 (§4.3-③)
    longest_30d_km: float = 0.0
    weekly_km_prev: float = 0.0
    weekly_km_cur: float = 0.0
    comfortable_km: float = 0.0
    load: Load = field(default_factory=Load)
    tier: Tier = Tier.INTERMEDIATE
    confidence: Confidence = Confidence.LOW
    flags: tuple[str, ...] = ()
    last_test_at: date | None = None
    next_test_due_at: date | None = None
    bmi: float | None = None
    last_run_at: date | None = None
    last_hard_run_at: datetime | None = None
    vdot_changes: tuple[VdotChange, ...] = ()
    rationale: tuple[str, ...] = ()

    def replace(self, **changes: Any) -> "RunnerState":
        return replace(self, **changes)


# ---------------------------------------------------------------- 모듈 D 파생

@dataclass(frozen=True)
class Split:
    """1분 스플릿 (§2.3). 활동 시간축 60초 단위. 마지막 불완전 스플릿은 만들지 않는다."""

    index: int
    start_s: float          # 활동 시간축
    end_s: float
    distance_m: float
    pace_sec_km: float | None
    avg_hr: float | None
    has_pause: bool
    pace_cv: float | None

    @property
    def speed_mps(self) -> float | None:
        return None if self.pace_sec_km is None else 1000.0 / self.pace_sec_km


@dataclass(frozen=True)
class ChartPoint:
    """결과 그래프 전용 점 (CHART_STEP_S 간격, 활동 시간축). 판정·AI 코멘트 입력에는 쓰지 않는다 [H, 스펙 외].

    페이스는 점 앞뒤 CHART_PACE_WINDOW_S 구간의 거리로, 심박은 직전 간격의 유효 샘플 평균으로 낸다.
    """

    t_active_s: float
    pace_sec_km: float | None
    avg_hr: float | None


@dataclass(frozen=True)
class KmSplit:
    """거리 스플릿 (KM_SPLIT_M 단위). 경계는 거리 보간, 시간은 활동 시간축.

    1분 스플릿(``Split``)과 축이 반대라 별도 타입이다. 마지막 잔여(PARTIAL)는 만들지 않는다.
    랭킹 PACE metric 후보 (ranking-contract §4, analysis-contract §19).
    """

    index: int              # 1부터. SPLIT_COMPLETED.splitIndex 와 같은 번호
    start_active_s: float
    end_active_s: float
    distance_m: float

    @property
    def duration_s(self) -> float:
        return self.end_active_s - self.start_active_s

    @property
    def pace_sec_km(self) -> float:
        return self.duration_s / (self.distance_m / 1000.0)


@dataclass(frozen=True)
class AlignedSegment:
    """§7.10-① 세그먼트 정렬 결과: 계획 vs 실제 + 세그먼트 합격 판정(②)."""

    idx: int
    label: str
    zone: Zone
    planned_min: float
    planned_pace_sec_km: float
    pct_vdot: float
    start_active_s: float | None
    end_active_s: float | None
    actual_min: float
    actual_distance_m: float
    actual_pace_sec_km: float | None
    pace_dev: float | None              # (실제 − 계획)/계획. 양수 = 느림
    completion: float                   # min(1, 실제/계획 시간)
    avg_hr: float | None                # 표시용. 판정에 쓰지 않음
    user_pauses: int
    tol: tuple[float, float] | None     # (빠른 쪽, 느린 쪽) 허용폭. None = 판정 대상 아님(jog)
    passed: bool | None
    score: float | None                 # 세그먼트 점수 0~100 (판정 대상만)

    @property
    def is_main(self) -> bool:
        return self.label in MAIN_LABELS


@dataclass(frozen=True)
class ComplianceResult:
    """§7.10-③ 세션 판정. 심박은 쓰지 않는다."""

    score: float
    label: str                          # 계획대로 / 대체로 / 벗어남 / 미완료
    main_completion: float
    direction_tags: tuple[str, ...]     # too_fast / too_slow / cut_short / paused_often
    alignment: str                      # events / planned
    rpe_used: float | None
    confidence: Confidence
    flags: tuple[str, ...]


@dataclass(frozen=True)
class ConditionResult:
    """§7.11 심박 상태 지표 — 판정이 아닌 "그날 상태"."""

    hr_cost_ratio: float | None
    decoupling_pct: float | None
    label: str | None                   # 낮음 / 평소 수준 / 조금 높음 / 높음 / None
    excluded_from_vdot: bool
    reason: str | None                  # 미산출 사유
    sample_count: int
    confidence: Confidence
    flags: tuple[str, ...]


@dataclass(frozen=True)
class RunMetrics:
    distance_m: float
    duration_s: float                   # 활동 시간
    elapsed_s: float                    # 벽시계
    avg_pace_sec_km: float | None
    avg_hr: float | None
    peak_hr_sustained: int | None
    pct_hrmax_avg: float | None
    hr_quality: Quality
    gps_quality: Quality
    pause_count_user: int
    pause_count_auto: int
    pause_total_s: float
    pre_run_hr: float | None
    srpe_load: float | None = None       # RPE × 활동 분 [E9]
    trimp_edwards: float | None = None   # 심박 있을 때만 [E8b]


@dataclass(frozen=True)
class RunAnalysis:
    run_id: str
    metrics: RunMetrics
    splits: tuple[Split, ...]
    steady_splits: tuple[Split, ...]
    decoupled: bool
    aligned: tuple[AlignedSegment, ...]
    alignment: str | None
    compliance: ComplianceResult | None
    condition: ConditionResult
    pauses: tuple[Pause, ...]           # 정제 후(자동 정지 포함) 최종 일시정지 목록
    flags: tuple[str, ...]
    km_splits: tuple[KmSplit, ...] = ()         # 거리 스플릿. 1km 미만이면 빈 튜플
    best_km_split: KmSplit | None = None        # 가장 빠른 거리 스플릿. 랭킹 후보
    chart_series: tuple[ChartPoint, ...] = ()   # 결과 그래프 전용. 판정에 쓰지 않는다


@dataclass(frozen=True)
class StateDelta:
    """모듈 D 출력. ``post_run.apply_delta``로 상태에 반영한다. confidence·flags 필수 (§0-6)."""

    run_id: str
    run_date: date
    vdot_before: float
    vdot_after: float
    vdot_band_after: tuple[float, float]
    vdot_passive: float | None
    passive_method: str | None            # "hr_ratio" | "staircase" | None
    vdot_changes_after: tuple[VdotChange, ...]
    hrmax_obs_after: int | None
    hrmax_after: int
    longest_30d_km: float
    weekly_km_prev: float
    weekly_km_cur: float
    comfortable_km: float
    load: Load
    next_test_due_at: date | None
    last_hard_run_at: datetime | None
    detrained_vdot: float | None          # 공백 감쇠가 적용됐으면 감쇠 후·갱신 전 vdot
    confidence: Confidence
    flags: tuple[str, ...]
    analysis: RunAnalysis
