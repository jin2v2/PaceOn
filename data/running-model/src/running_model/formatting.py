"""표시층 포맷 헬퍼. 계산 층은 float만 다루고, 문자열은 여기서만 만든다 (§11)."""

from __future__ import annotations


def fmt_pace(sec_per_km: float | None) -> str:
    if sec_per_km is None:
        return "-"
    m, s = divmod(int(round(sec_per_km)), 60)
    return f"{m}:{s:02d}"


def fmt_time(minutes: float) -> str:
    h, rem = divmod(int(round(minutes * 60)), 3600)
    m, s = divmod(rem, 60)
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"
