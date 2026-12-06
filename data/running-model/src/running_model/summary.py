"""Partial end-summary analysis. Never calls state updates or full-run inference."""

import math
from dataclasses import dataclass

from .core.formulas import pace_sec_per_km

SUMMARY_VERSION = "summary-v1"
UNAVAILABLE = {
    "compliance": "prescription_and_segment_distance_time_required",
    "hr_condition": "aligned_hr_speed_features_and_personal_baseline_required",
    "runner_state": "server_context_and_qualified_analysis_required",
}


@dataclass(frozen=True)
class SummaryInput:
    distance_m: float
    active_duration_s: int
    reported_avg_hr_bpm: float | None
    reported_avg_speed_mps: float | None
    reported_avg_pace_sec_per_km: float | None


def analyze_summary(value: SummaryInput) -> dict:
    """Keep device observations distinct from the ratio derived from distance/time.

    No pause/elapsed time, HR quality, maximum HR, validity, RPE or state is inferred.
    The caller validates transport IDs and units before constructing this input.
    """
    if type(value.active_duration_s) is not int or value.active_duration_s < 0:
        raise ValueError("Invalid active duration")
    for number in (value.distance_m, value.reported_avg_hr_bpm,
                   value.reported_avg_speed_mps, value.reported_avg_pace_sec_per_km):
        if number is not None and (type(number) not in (int, float)
                                   or not math.isfinite(number) or number < 0):
            raise ValueError("Invalid summary number")
    if value.distance_m is None or value.reported_avg_hr_bpm == 0:
        raise ValueError("Invalid distance or heart rate")
    derived = None
    if value.distance_m > 0 and value.active_duration_s > 0:
        speed_mpm = value.distance_m / value.active_duration_s * 60
        if math.isfinite(speed_mpm) and speed_mpm > 0:
            candidate = pace_sec_per_km(speed_mpm)
            if math.isfinite(candidate) and candidate > 0:
                derived = candidate
    return {
        "distance_m": value.distance_m,
        "active_duration_s": value.active_duration_s,
        "reported_avg_hr_bpm": value.reported_avg_hr_bpm,
        "reported_avg_speed_mps": value.reported_avg_speed_mps,
        "reported_avg_pace_sec_per_km": value.reported_avg_pace_sec_per_km,
        "pace_from_active_time_sec_per_km": derived,
        "unavailable": dict(UNAVAILABLE),
    }
