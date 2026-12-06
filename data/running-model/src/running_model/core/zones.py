"""모듈 B — 심박존 정의와 강도 매핑 (§5). 존·페이스·심박 표는 저장하지 않고 vdot·hrmax에서 매번 계산한다."""

from __future__ import annotations

from ..config import DEFAULT_CONFIG, Config, ZoneSpec
from ..schemas import Zone
from .formulas import pace_for_pct_vdot


def zone_spec(zone: Zone | str, cfg: Config = DEFAULT_CONFIG) -> ZoneSpec:
    return cfg.zone(str(zone))


def zone_pace_range(vdot: float, zone: Zone | str, cfg: Config = DEFAULT_CONFIG) -> tuple[float, float]:
    """(느린 페이스, 빠른 페이스) 초/km. 존 하단 %VDOT → 느린 쪽."""
    lo, hi = zone_spec(zone, cfg).pct_vdot
    return pace_for_pct_vdot(lo, vdot, cfg), pace_for_pct_vdot(hi, vdot, cfg)


def zone_hr_range(hrmax: int | None, zone: Zone | str, cfg: Config = DEFAULT_CONFIG) -> tuple[int, int] | None:
    """(하한, 상한) bpm. hrmax 없으면 None (심박 없는 사용자에게는 페이스만)."""
    if hrmax is None:
        return None
    lo, hi = zone_spec(zone, cfg).pct_hrmax
    return int(round(lo * hrmax)), int(round(hi * hrmax))


def pct_hrmax_for_pct_vdot(pct_vdot: float, cfg: Config = DEFAULT_CONFIG) -> float:
    """§5.3 (%VO2max, %HRmax) 점열 선형 보간. 양끝 밖은 클램프. Swain 변환은 쓰지 않는다."""
    pts = cfg.HR_INTERP_POINTS
    if pct_vdot <= pts[0][0]:
        return pts[0][1]
    for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
        if x0 <= pct_vdot <= x1:
            return y0 + (y1 - y0) * (pct_vdot - x0) / (x1 - x0)
    return pts[-1][1]


def hr_target_for_pct(pct_vdot: float, hrmax: int | None, cfg: Config = DEFAULT_CONFIG) -> int | None:
    if hrmax is None:
        return None
    return int(round(pct_hrmax_for_pct_vdot(pct_vdot, cfg) * hrmax))


def zone_for_pct_vdot(pct_vdot: float, cfg: Config = DEFAULT_CONFIG) -> Zone:
    """세그먼트 %VDOT → 존. 범위 사이 공백(0.74–0.75, 0.88–0.95)과 양끝 밖은 가장 가까운 존."""
    return _nearest_zone(pct_vdot, [spec.pct_vdot for spec in cfg.ZONES])


def zone_for_pct_hrmax(pct_hrmax: float, cfg: Config = DEFAULT_CONFIG) -> Zone:
    """%HRmax → 존 (존별 시간 비중 계산용). 양끝 밖은 가장 가까운 존."""
    return _nearest_zone(pct_hrmax, [spec.pct_hrmax for spec in cfg.ZONES])


def _nearest_zone(value: float, ranges: list[tuple[float, float]]) -> Zone:
    zones = list(Zone)
    for z, (lo, hi) in zip(zones, ranges):
        if lo <= value <= hi:
            return z
    best = min(range(len(zones)), key=lambda i: min(abs(value - ranges[i][0]), abs(value - ranges[i][1])))
    return zones[best]


def zone_table(vdot: float, hrmax: int | None, cfg: Config = DEFAULT_CONFIG) -> dict[Zone, dict]:
    """§5.2 형태의 존 표. 페이스는 초/km(float), 심박은 bpm(int) 또는 None."""
    out: dict[Zone, dict] = {}
    for z in Zone:
        spec = zone_spec(z, cfg)
        slow, fast = zone_pace_range(vdot, z, cfg)
        out[z] = {
            "label": spec.label,
            "daniels": spec.daniels,
            "pct_vdot": spec.pct_vdot,
            "pct_hrmax": spec.pct_hrmax,
            "pace_sec_km": (slow, fast),
            "hr_bpm": zone_hr_range(hrmax, z, cfg),
        }
    return out
