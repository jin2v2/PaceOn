"""§8 상수표 → config. 정책값은 전부 여기에서만 정의한다 (§0-3, 하드코딩 금지).

각 필드 주석은 ``[근거ID, 등급]`` 형식이다. 등급(§9 상단):
  A  동료심사·대규모/반복 검증 또는 공식 지침 채택
  B  동료심사 단일 연구, 또는 널리 채택된 실무 권위서
  C  근거 약함/논쟁 중, 실무 관행
  H  휴리스틱(출처 없음, 튠 대상)

스펙에 없는 값을 새로 추가한 경우는 ``[H, 스펙 외]``로 표시하고 이유를 적었다.
근거 서지는 하단 ``EVIDENCE`` 참고 (§9 요약).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from types import MappingProxyType
from typing import Mapping


@dataclass(frozen=True)
class ZoneSpec:
    """존 하나의 정의. %VDOT(=%VO2max)와 %HRmax 쌍은 Daniels가 제시한 쌍을 그대로 쓴다 (§5.1)."""

    label: str
    pct_vdot: tuple[float, float]
    pct_hrmax: tuple[float, float]
    daniels: str


@dataclass(frozen=True)
class Config:
    # ---------- 출처 판 기록 (§5.1 주의, §9 교정 (4)) ----------
    DANIELS_EDITION: str = "Daniels' Running Formula 2nd ed. (2005) / 공식 VDOT 계산기 값"  # [E1, B]
    RIEGEL_EXPONENT: float = 1.06  # [E6, C] 논문 지수는 그룹별 1.05~1.08(남자 러닝 1.077). 1.06은 관행값

    # ---------- E1. Daniels & Gilbert 공식 ----------
    DANIELS_VO2_COEF: tuple[float, float, float] = (-4.60, 0.182258, 0.000104)  # [E1, B]
    DANIELS_PCT_COEF: tuple[float, float, float, float, float] = (
        0.8, 0.1894393, -0.012778, 0.2989558, -0.1932605,
    )  # [E1, B]

    # ---------- 모듈 B. 존 (§5.1, 2판 기준) ----------
    ZONES: tuple[ZoneSpec, ...] = (
        ZoneSpec("회복", (0.59, 0.66), (0.65, 0.72), "E 하단"),      # Z1 [E1, B]
        ZoneSpec("편함", (0.66, 0.74), (0.72, 0.79), "E 상단"),      # Z2 [E1, B]
        ZoneSpec("보통", (0.75, 0.84), (0.80, 0.89), "M"),           # Z3 [E1, B]
        ZoneSpec("힘듦", (0.83, 0.88), (0.88, 0.92), "T"),           # Z4 [E1, B]
        ZoneSpec("매우 힘듦", (0.95, 1.00), (0.97, 1.00), "I"),      # Z5 [E1, B]
    )
    # §5.3 %VDOT → %HRmax 선형 보간 점열(오름차순). 양끝 밖은 클램프.
    HR_INTERP_POINTS: tuple[tuple[float, float], ...] = (
        (0.59, 0.65), (0.74, 0.79), (0.75, 0.80), (0.83, 0.88),
        (0.84, 0.89), (0.88, 0.92), (0.95, 0.97), (1.00, 1.00),
    )  # [E1, B]

    # ---------- 모듈 A. 테스트 ----------
    TEST_DURATIONS_MIN: tuple[int, int] = (6, 12)  # [E5a B / E5b A / E2 B]
    EASY_TEST_MIN: int = 20  # [H] R1 편한 러닝 길이
    TEST_DURATION_TOL_S: float = 15.0  # [H, 스펙 외] 타이머 오차 허용. 이보다 짧으면 미완주
    # 테스트 중 멈춘 시간 합계 허용 [H, 스펙 외]. 신발끈·신호 대기처럼 불가피한 정지를 무효로 만들지 않는다.
    # 6·12분은 측정 구간과 겹친 모든 정지(버튼 포함), 20분은 버튼 없이 멈춘 시간만 센다(버튼 정지는 워치가 그만큼 더 뛴다).
    # 거리는 벽시계 구간으로 재므로 허용해도 기록은 낮게 나올 뿐 부풀지 않는다. 앱 안내 문구의 "30초"와 같은 값이다.
    TEST_PAUSE_TOL_S: float = 30.0
    COOPER_COEF: tuple[float, float] = (504.9, 44.73)  # [E2, B] 원논문 회귀의 역산식(derived from)
    TANAKA_COEF: tuple[float, float] = (208.0, 0.7)  # [E4, A]
    SWAIN_DERIVED_COEF: tuple[float, float] = (37.182, 0.6463)  # [E3, B(파생식)] %HRmax = 37.182 + 0.6463·%VO2max
    SWAIN_VALID_PCT_HRMAX: tuple[float, float] = (0.63, 0.92)  # [E3, B] 유효범위 밖 외삽 금지
    HRMAX_SUSTAIN_S: float = 10.0  # [H] 최고 심박 인정에 필요한 지속 시간
    HRMAX_CEIL: int = 220  # [H] §7.6 갱신 상한
    R1_HR_SKIP_S: float = 300.0  # [E14, B] R1 평균 심박은 5분 이후 샘플만 (심박 상승 지연)
    R1_WALK_MAX_MIN: float = 3.0  # [H] 연속 달리기 플래그·능력 등급 기준. R2·R3 생략에는 쓰지 않음
    # 걷기 임계 = max(WALK_SPEED_FLOOR_MPS, WALK_SPEED_RATIO × 그 러닝의 시간 가중 중앙 속도) [H, 스펙 외]
    # 절대값 2.0 m/s(8:20/km) 하나만 쓰면 VDOT 25 러너의 Z2 처방(8:22~9:06/km)이 걷기로 판정되는 내부 모순이 생긴다.
    # 비율 항은 "그 러너의 평소보다 확실히 느린 구간", 하한 항은 전 구간이 걷기 속도인 기록을 구분하는 기준이다.
    WALK_SPEED_FLOOR_MPS: float = 1.5  # [H, 스펙 외] 빠른 걷기 1.5~1.9 m/s 의 하단
    WALK_SPEED_RATIO: float = 0.7  # [H, 스펙 외]
    TIER_BOUNDS: tuple[float, float] = (30.0, 45.0)  # [H] beginner <30 ≤ intermediate ≤45 < advanced
    VDOT_MISMATCH_TH: float = 2.5  # [H] Daniels 표에서 2.5 ≈ 5K 1분 차
    PACING_FAIL_RATIO: float = 1.15  # [H]
    PACING_WINDOW_MIN: float = 3.0  # [H] 12분 테스트 앞/뒤 비교 창
    SUBMAX_RPE_TH: float = 8.0  # [E9 B, E18 B] CR10 8 = "very hard"
    SUBMAX_HR_RATIO: float = 0.85  # [H] E4 기반
    DPRIME_RANGE_M: tuple[float, float] = (0.0, 600.0)  # [E5c, C] 느슨한 범위
    EASY_NOT_EASY_HR: float = 0.82  # [E1, B]
    BMI_FLAG: float = 30.0  # [E16, C]
    VDOT_BAND_INIT: Mapping[str, float] = field(
        default_factory=lambda: MappingProxyType({"high": 1.5, "medium": 2.5, "low": 4.0})
    )  # [H]
    VDOT_BAND_SHRINK: float = 0.95  # [H] 유효 갱신 1회마다 폭 ×0.95
    VDOT_BAND_MIN_HALF: float = 0.5  # [H] 하한 ±0.5

    # ---------- 모듈 C. 세션 빌더 (§6.2) ----------
    E_PCT_BY_DURATION: tuple[tuple[float, float], ...] = ((45.0, 0.70), (75.0, 0.66))  # [H, E1 범위 내] (≤분, %VDOT)
    E_PCT_LONG: float = 0.62  # [H, E1 범위 내] >75분
    Z1_OFFSET: float = -0.06  # [H]
    Z1_FLOOR: float = 0.59  # [E1, B] E 하단
    M_PCT: float = 0.80  # [E1, B]
    T_PCT: float = 0.88  # [E1, B]
    I_PCT: float = 1.00  # [E1, B]
    WU_PCT: float = 0.62  # [H]
    CD_PCT: float = 0.62  # [H]
    JOG_PCT: float = 0.55  # [H]
    QUALITY_MIN_TOTAL_MIN: float = 25.0  # [H] WU 8 + 본세트 ≥10 + CD 5
    Z3_WU_BY_DURATION: tuple[tuple[float, float], ...] = ((30.0, 5.0),)  # [E1/H] ≤30분 → WU 5
    Z3_WU_LONG: float = 8.0  # [E1/H]
    Z3_CD_MIN: float = 5.0  # [E1/H]
    Z3_MAIN_MIN_MIN: float = 5.0  # [H, 스펙 외] M 본세트 최소. 미달이면 Z2로 빌드 (음수 구간 방지)
    Z4_WU_BY_DURATION: tuple[tuple[float, float], ...] = ((30.0, 8.0), (45.0, 10.0))  # [H]
    Z4_WU_LONG: float = 12.0  # [H]
    T_WORK_BY_DURATION: tuple[tuple[float, float], ...] = ((30.0, 15.0), (45.0, 20.0))  # [H]
    T_WORK_LONG: float = 30.0  # [H]
    T_CONT_MAX_MIN: float = 20.0  # [E1, B] "T런 약 20분"
    T_CRUISE_REPS: int = 3  # [E1 B / H]
    T_CRUISE_REST_MIN: float = 1.0  # [E1 B / H]
    Z5_WU_BY_DURATION: tuple[tuple[float, float], ...] = ((30.0, 8.0), (45.0, 12.0))  # [H]
    Z5_WU_LONG: float = 15.0  # [H]
    Z5_CD_BY_DURATION: tuple[tuple[float, float], ...] = ((30.0, 7.0), (45.0, 5.0))  # [H]
    Z5_CD_LONG: float = 10.0  # [H]
    I_SHORT_SESSION_MIN: float = 30.0  # [H] 이하면 반복 3분/회복 2분
    I_REP_MIN_SHORT: float = 3.0  # [E1, B] 3~5분
    I_REP_MIN: float = 4.0  # [E1, B]
    I_REST_MIN_SHORT: float = 2.0  # [H] ≤ 반복 시간
    I_REST_MIN: float = 3.0  # [H]
    I_VOLUME_CAP_KM: float = 10.0  # [E1, B]
    I_VOLUME_PCT_WEEKLY: float = 0.08  # [E1, B]
    I_VOLUME_FLOOR_KM: float = 2.0  # [H] 저주행 러너 보정
    SESSION_DIST_CAP_RATIO: float = 1.10  # [E10, A−] 하드 캡
    WEEKLY_INCREASE_FLAG: float = 1.20  # [E11, B/C] 소프트 플래그
    WU_MIN: float = 8.0  # [H]
    CD_MIN: float = 5.0  # [H]
    CD_MAX: float = 15.0  # [H]
    MIN_SEGMENT_MIN: float = 0.01  # [H] 이 미만 세그먼트 제거
    TIME_UNFILLED_TOL_MIN: float = 0.5  # [H] 이보다 남으면 time_unfilled 플래그

    # ---------- 모듈 D. 품질·스플릿 (§2.3, §7.3) ----------
    HR_MIN: int = 40  # [H]
    HR_MAX: int = 220  # [H]
    HR_JUMP_MAX_BPM_S: float = 15.0  # [H]
    HR_VALID_RATIO_MIN: float = 0.80  # [H] 유효 측정 / 새 측정(stale 복사본 제외). 분모가 전체 샘플이면 케이던스를 재게 됨
    HR_COVERAGE_WINDOW_S: float = 10.0  # [H, 스펙 외] 유효 심박 측정에서 이 시간 이내인 활동 시간을 "커버됨"으로 봄 (HRMAX_SUSTAIN_S·GPS_STILL_S 와 동일값)
    HR_COVERAGE_MIN: float = 0.80  # [H, 스펙 외] 커버된 활동 시간 비율 하한. 유효성과 커버리지 둘 다 만족해야 hr_quality=ok
    GPS_SPEED_MAX_MPS: float = 8.0  # [H] 2:05/km
    GPS_STILL_S: float = 10.0  # [H] 이 이상 정지 = pause
    GPS_STILL_SPEED_MPS: float = 0.3  # [H, 스펙 외] "정지" 판정 속도
    GPS_REMOVED_RATIO_MAX: float = 0.05  # [H]
    SPLIT_SEC: float = 60.0  # [H] 1분 스플릿
    KM_SPLIT_M: float = 1000.0  # [H, 스펙 외] 거리 스플릿 단위. 랭킹 최고 페이스 후보 (ranking-contract §4)
    CHART_STEP_S: float = 5.0  # [H, 스펙 외] 결과 그래프 전용 점 간격. 판정에는 1분 스플릿만 쓴다
    CHART_PACE_WINDOW_S: float = 20.0  # [H, 스펙 외] 그래프 점 페이스를 낼 앞뒤 구간 합. 1Hz GPS 잡음 완화
    PACE_CV_WINDOW_S: float = 10.0  # [H, 스펙 외] 스플릿 내 변동계수 계산용 부분창(1Hz 잡음 완화)
    SPLIT_PACE_CV_MAX: float = 0.08  # [H]
    STEADY_START_S: float = 300.0  # [E14, B]
    STEADY_HR_RANGE: tuple[float, float] = (0.63, 0.92)  # [E3 B, E3b A]
    DECOUPLING_TH: float = 0.05  # [E14, B]
    DECOUPLING_MIN_SPLITS: int = 4  # [H, 스펙 외] 전/후반 각 2개 이상일 때만 판정
    MIN_STEADY_SPLITS: int = 5  # [H]

    # ---------- 모듈 D. 갱신 (§7.4~7.9) ----------
    EMA_ALPHA: float = 0.15  # [H]
    VDOT_RATE_LIMIT_14D: float = 1.0  # [H; E15 B, E15b A로 정당화]
    RATE_LIMIT_WINDOW_D: int = 14  # [H]
    STAIRCASE_UP: float = 0.3  # [H, E1 규칙 분해]
    STAIRCASE_DOWN: float = 0.5  # [H, E1 규칙 분해]
    STAIRCASE_COMPLETION: float = 0.90  # [H]
    STAIRCASE_PACE_TOL_OK: float = 0.02  # [H]
    STAIRCASE_PACE_TOL_FAIL: float = 0.05  # [H]
    STAIRCASE_RPE_OK: float = 6.0  # [H, E9]
    STAIRCASE_RPE_FAIL: float = 9.0  # [H, E9]
    EDWARDS_ZONES: tuple[tuple[float, float, int], ...] = (
        (0.50, 0.60, 1), (0.60, 0.70, 2), (0.70, 0.80, 3), (0.80, 0.90, 4), (0.90, 1.01, 5),
    )  # [E8b, C] (%HRmax lo, hi, 가중치)
    EWMA_TAU_ATL_D: float = 7.0  # [E8 B, E8c C]
    EWMA_TAU_CTL_D: float = 42.0  # [E8 B, E8c C]
    LOAD_WINDOW_D: int = 7  # [E8b/E9] 7일 합
    LONGEST_WINDOW_D: int = 30  # [E10, A−]
    COMFORTABLE_RPE_MAX: float = 4.0  # [H] comfortable_km 갱신 기준
    HARD_INTERVAL_H: float = 48.0  # [H] hard_within_48h
    RETEST_INTERVAL_D: int = 28  # [E15 B, E15b A]
    RETEST_MAX_GAP_D: int = 56  # [H]
    PASSIVE_DRIFT_RETEST: float = 2.0  # [H]
    DETRAIN_START_D: int = 14  # [E12, B]
    DETRAIN_PER_WEEK: float = 0.02  # [H, E12 범위 내]
    DETRAIN_FLOOR: float = 0.90  # [H, E12 범위 내]

    # ---------- §2.5 워치 어댑터 (HR_MIN/HR_MAX/HR_JUMP/HR_VALID_RATIO_MIN/GPS_SPEED_MAX_MPS 재사용) ----------
    ADAPTER_SEQ_GAP_FLAG_RATIO: float = 0.05  # [H] 유실 메시지 비율 상한 → transport_quality_low
    ADAPTER_PACE_SPEED_MISMATCH: float = 0.02  # [H] |1000/speed − pace|/pace
    ADAPTER_PAUSE_DIST_GROW_M: float = 5.0  # [H] 일시정지 중 거리 증가 허용

    # ---------- §7.10 컴플라이언스 (페이스 단일 판정) ----------
    # 라벨별 (빠른 쪽 한계, 느린 쪽 한계, 완료율 하한). 허용폭 3~5%는 GPS 거리 오차 [E21, B], "빨리 뛰면 실패"는 [E22, A/B]
    COMPLIANCE_TOL: Mapping[str, tuple[float, float, float]] = field(default_factory=lambda: MappingProxyType({
        "WU": (-0.03, 0.15, 0.80), "CD": (-0.03, 0.15, 0.80),
        "E": (-0.03, 0.10, 0.90), "M": (-0.04, 0.04, 0.90),
        "T": (-0.04, 0.04, 0.90), "I": (-0.05, 0.05, 0.90),
    }))
    COMPLIANCE_HILLY_GAIN_M_PER_KM: float = 15.0  # [H] altitude 있을 때만 (§12 미결)
    COMPLIANCE_HILLY_EXTRA_TOL: float = 0.03  # [H]
    COMPLIANCE_PACE_PENALTY: float = 50.0  # [H] 세그먼트 점수 = 100 − 50 × 초과량/허용폭
    COMPLIANCE_MAIN_WEIGHT: float = 0.7  # [H] 본세트 0.7 + WU/CD 0.3
    COMPLIANCE_LABELS: tuple[tuple[float, str], ...] = ((85.0, "계획대로"), (70.0, "대체로"), (0.0, "벗어남"))  # [H]
    COMPLIANCE_INCOMPLETE_COMPLETION: float = 0.60  # [H] 본세트 완료율 미달 → 미완료
    COMPLIANCE_ON_PLAN_MIN_COMPLETION: float = 0.90  # [H] 계획대로 요건 · cut_short 기준
    COMPLIANCE_USER_PAUSES_TAG: int = 2  # [H] 본세트 내 수동 정지 ≥ 2 → paused_often

    # ---------- §7.11 심박 상태 지표 ----------
    CONDITION_SEG_HEAD_EXCLUDE_S: float = 90.0  # [E14, B] 각 세그먼트 첫 90초 제외(심박 지연)
    CONDITION_MIN_SEGMENT_S: float = 60.0  # [H] 제외 후 남은 길이 하한
    CONDITION_LEVELS: tuple[tuple[float, str], ...] = (
        (-0.03, "낮음"), (0.02, "평소 수준"), (0.05, "조금 높음"), (9.9, "높음"),
    )  # [E24, B] 저강도 심박 일간 CV 4~5% → ±2%/5%
    CONDITION_DECOUPLING_TH: float = 0.05  # [E14, B]
    CONDITION_MIN_SAMPLES: int = 60  # [H] ≈ 1분
    CONDITION_HIGH_CONFIDENCE_SAMPLES: int = 300  # [H, 스펙 외] ≥ 5분 유효 샘플이면 high

    # ---------- C층 리포트 / 통계 (저장 설계 v0.3 §2.7, §2.8) ----------
    LEVEL_CHANGED_MIN_DELTA: float = 0.3  # [H] level.changed = |Δvdot| ≥ 0.3
    REPORT_RACE_DISTANCES_M: Mapping[str, float] = field(
        default_factory=lambda: MappingProxyType({"5k": 5000.0, "10k": 10000.0}))
    STATE_RACE_DISTANCES_M: Mapping[str, float] = field(default_factory=lambda: MappingProxyType({
        "1k": 1000.0, "3k": 3000.0, "5k": 5000.0, "10k": 10000.0, "half": 21097.5, "full": 42195.0}))
    EASY_HR_BAND: tuple[float, float] = (0.70, 0.79)  # [E1, B] Z2 %HRmax. pace_at_easy_hr 지표

    def zone(self, code: str) -> ZoneSpec:
        return self.ZONES[int(str(code)[1]) - 1]


DEFAULT_CONFIG = Config()


# §9 근거 자료 요약: ID → (등급, 서지). 상세 검증 메모는 docs/running_model_spec_v0.1.md §9.
EVIDENCE: Mapping[str, tuple[str, str]] = MappingProxyType({
    "E1": ("B", "Daniels J, Gilbert J. Oxygen Power. 1979 / Daniels' Running Formula, Human Kinetics 1998–2021"),
    "E2": ("B", "Cooper KH. A means of assessing maximal oxygen intake. JAMA 1968;203(3):201-204. doi:10.1001/jama.1968.03140030033008"),
    "E3": ("B", "Swain DP et al. Target heart rates for the development of cardiorespiratory fitness. MSSE 1994;26(1):112-116 (회귀식은 파생식)"),
    "E3b": ("A", "Swain DP, Leutholtz BC. MSSE 1997;29(3):410-414 / Swain et al. MSSE 1998 / ACSM Position Stand 1998, 2011"),
    "E4": ("A", "Tanaka H, Monahan KD, Seals DR. Age-predicted maximal heart rate revisited. JACC 2001;37(1):153-156"),
    "E5": ("A", "Monod H, Scherrer J. The work capacity of a synergic muscular group. Ergonomics 1965;8(3):329-338"),
    "E5a": ("B", "Hill DW. The critical power concept: a review. Sports Med 1993;16(4):237-254"),
    "E5b": ("A", "Jones AM et al. Critical power. MSSE 2010;42(10):1876-1890 / Poole DC et al. MSSE 2016;48:2320-2334"),
    "E5c": ("B", "Galbraith A et al. A single-visit field test of critical speed. IJSPP 2014;9(6):931-935"),
    "E6": ("C", "Riegel PS. Athletic records and human endurance. American Scientist 1981;69(3):285-290"),
    "E7": ("B", "Vickers AJ, Vertosick EA. BMC Sports Sci Med Rehabil 2016;8:26"),
    "E8": ("B", "Banister EW et al. A systems model of training for athletic performance. Aust J Sports Med 1975;7(3):57-61"),
    "E8b": ("C", "Edwards S. The Heart Rate Monitor Book. Fleet Feet Press, 1993"),
    "E8c": ("C", "Coggan A. Performance Management Chart (TrainingPeaks)"),
    "E9": ("B", "Foster C et al. A new approach to monitoring exercise training. JSCR 2001;15(1):109-115"),
    "E10": ("A-", "Frandsen JSB, …, Nielsen RO. How much running is too much? BJSM 2025;59(17):1203-1210. doi:10.1136/bjsports-2024-109380"),
    "E10b": ("A", "Impellizzeri FM et al. ACWR: conceptual issues and fundamental pitfalls. IJSPP 2020;15(6):907-913 등 (ACWR 미채택 근거)"),
    "E11": ("B/C", "Buist I et al. AJSM 2008;36(1):33-39 / Nielsen RO et al. JOSPT 2014;44(10):739-747 / Damsted C et al. JOSPT 2019"),
    "E12": ("B", "Coyle EF et al. J Appl Physiol 1984;57(6):1857-1864 / Mujika I, Padilla S. Sports Med 2000;30(2):79-87"),
    "E13b": ("A", "Riebe D et al. Updating ACSM's recommendations for exercise preparticipation health screening. MSSE 2015;47(11):2473-2479"),
    "E14": ("B", "Coyle EF, González-Alonso J. Cardiovascular drift during prolonged exercise. ESSR 2001;29(2):88-92 / Wingo JE et al."),
    "E15": ("B", "Katch VL, Sady SS, Freedson P. Biological variability in maximum aerobic power. MSSE 1982;14(1):21-25"),
    "E15b": ("A", "Milanović Z, Sporiš G, Weston M. Sports Med 2015;45(10):1469-1481"),
    "E16": ("C", "Buist I et al. Predictors of running-related injuries in novice runners. AJSM 2010;38(2):273-280"),
    "E18": ("B", "Scherr J et al. Eur J Appl Physiol 2013;113(1):147-155 (Borg 6–20 척도)"),
    "E21": ("B", "Gilgen-Ammann R, Schweizer T, Wyss T. Accuracy of distance recordings in eight positioning-enabled sport watches. JMIR mHealth uHealth 2020;8(6):e17118. doi:10.2196/17118"),
    "E22": ("B/A", "Foster C et al. S Afr J Sports Med 2001;8(2):3-7 / Inoue A et al. Sports Med Open 2022;8:35 (편한 날을 세게 뛰는 편차)"),
    "E23": ("B", "Gillinov S et al. MSSE 2017;49(8):1697-1703 / Pasadyn SR et al. Cardiovasc Diagn Ther 2019;9(4):379-385 (손목 심박 오차)"),
    "E24": ("B", "Lamberts RP et al. Variation in heart rate during submaximal exercise. JSCR 2004;18(3):641-645"),
})
