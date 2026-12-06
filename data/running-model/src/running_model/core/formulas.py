"""E1/E2/E3/E4/E5/E6 공식. 순수 함수. 계수는 config에서만 읽는다.

함수 이름은 스펙 §11 / 부록 A와 1:1로 맞췄다.
"""

from __future__ import annotations

import math
from typing import Iterable

from ..config import DEFAULT_CONFIG, Config


# ---------- E1. Daniels & Gilbert (1979) ----------

def vo2_at_speed(v_mpm: float, cfg: Config = DEFAULT_CONFIG) -> float:
    """달리기 속도(m/min) → 산소 소비량(ml/kg/min). [E1, B]"""
    c0, c1, c2 = cfg.DANIELS_VO2_COEF
    return c0 + c1 * v_mpm + c2 * v_mpm * v_mpm


def pct_vo2max_sustainable(t_min: float, cfg: Config = DEFAULT_CONFIG) -> float:
    """t분 최대 노력에서 유지 가능한 VO2max 비율. 6분 ≈ 1.069, 12분 ≈ 0.992. [E1, B]"""
    p0, p1, k1, p2, k2 = cfg.DANIELS_PCT_COEF
    return p0 + p1 * math.exp(k1 * t_min) + p2 * math.exp(k2 * t_min)


def vdot_from_effort(dist_m: float, t_min: float, cfg: Config = DEFAULT_CONFIG) -> float:
    """최대 노력 기록(거리 m, 시간 분) → VDOT. [E1, B]"""
    return vo2_at_speed(dist_m / t_min, cfg) / pct_vo2max_sustainable(t_min, cfg)


def speed_for_vo2(vo2: float, cfg: Config = DEFAULT_CONFIG) -> float:
    """VO2 → 속도(m/min). 2차식의 양의 근. [E1, B]"""
    c0, c1, c2 = cfg.DANIELS_VO2_COEF
    a, b, c = c2, c1, c0 - vo2
    return (-b + math.sqrt(b * b - 4 * a * c)) / (2 * a)


def pace_sec_per_km(v_mpm: float) -> float:
    return 60000.0 / v_mpm


def speed_mpm_from_pace(pace_sec_km: float) -> float:
    return 60000.0 / pace_sec_km


def pace_for_pct_vdot(pct: float, vdot: float, cfg: Config = DEFAULT_CONFIG) -> float:
    """%VDOT × VDOT = VO2 → 속도 역산 → 초/km (§5.2)."""
    return pace_sec_per_km(speed_for_vo2(pct * vdot, cfg))


def race_time_min(vdot: float, dist_m: float, cfg: Config = DEFAULT_CONFIG) -> float:
    """VDOT와 거리 → 최대 노력 예상 시간(분). 이분탐색. [E1, B]"""
    lo, hi = 0.5, 600.0
    for _ in range(100):
        mid = (lo + hi) / 2
        if vdot_from_effort(dist_m, mid, cfg) > vdot:
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2


# ---------- E5. Critical Speed (Monod & Scherrer 1965; Hill 1993; Jones 2010) ----------

def critical_speed(d1_m: float, t1_s: float, d2_m: float, t2_s: float) -> tuple[float, float]:
    """두 점 (t, d)에 직선 d = CS·t + D′. 반환 (CS m/s, D′ m). D′는 참고용 [E5c, B]."""
    cs = (d2_m - d1_m) / (t2_s - t1_s)
    d_prime = d1_m - cs * t1_s
    return cs, d_prime


# ---------- E2. Cooper (1968) 역산식 ----------

def cooper_vo2max(dist12_m: float, cfg: Config = DEFAULT_CONFIG) -> float:
    """(d12 − 504.9)/44.73. 원논문 회귀(miles = 0.3138 + 0.0278·VO2max)의 역산(derived from). [E2, B]"""
    offset, slope = cfg.COOPER_COEF
    return (dist12_m - offset) / slope


# ---------- E4. Tanaka (2001) ----------

def hrmax_tanaka(age: float, cfg: Config = DEFAULT_CONFIG) -> float:
    a, b = cfg.TANAKA_COEF
    return a - b * age


# ---------- E3. Swain 1994 파생 회귀 (유효범위 63~92 %HRmax) ----------

def swain_pct_vo2max(pct_hrmax: float, cfg: Config = DEFAULT_CONFIG) -> float | None:
    """%HRmax(0~1) → %VO2max(0~1). 유효범위 밖이면 None(외삽 금지). [E3, B(파생식)]"""
    lo, hi = cfg.SWAIN_VALID_PCT_HRMAX
    if not (lo <= pct_hrmax <= hi):
        return None
    intercept, slope = cfg.SWAIN_DERIVED_COEF
    return (pct_hrmax * 100.0 - intercept) / slope / 100.0


# ---------- 개인별 HR–VO2 직선 (E3b) ----------

def fit_line(points: Iterable[tuple[float, float]]) -> tuple[float, float]:
    """[(x, y)] → (a, b) for y = a + b·x (최소제곱; 2점이면 정확히 지나는 직선)."""
    pts = list(points)
    n = len(pts)
    if n < 2:
        raise ValueError("fit_line needs at least two points")
    sx = sum(x for x, _ in pts)
    sy = sum(y for _, y in pts)
    sxx = sum(x * x for x, _ in pts)
    sxy = sum(x * y for x, y in pts)
    denom = n * sxx - sx * sx
    if denom == 0:
        raise ValueError("fit_line: degenerate x values")
    b = (n * sxy - sx * sy) / denom
    a = (sy - b * sx) / n
    return a, b


# ---------- E6. Riegel (1981) — 교차 검증 전용 ----------

def riegel_time_min(t_known_min: float, d_known_m: float, d_target_m: float,
                    cfg: Config = DEFAULT_CONFIG) -> float:
    return t_known_min * (d_target_m / d_known_m) ** cfg.RIEGEL_EXPONENT


# ---------- 기타 ----------

def bmi(weight_kg: float, height_cm: float) -> float:
    h = height_cm / 100.0
    return weight_kg / (h * h)
