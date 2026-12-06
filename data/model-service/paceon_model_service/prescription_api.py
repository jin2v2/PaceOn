"""Authenticated backend-facing prescription calculation; no database writes.

The service owns the numeric prescription ID and creation timestamp. Keep the
returned model_context alongside the plan: rounded display segments cannot be
used to reconstruct the exact plan used for later compliance analysis.
"""
from dataclasses import asdict
from decimal import Decimal, ROUND_HALF_UP
import math
from uuid import UUID

from running_model.records import json_ready
from running_model.schemas import Confidence, RunnerState, Zone
from running_model.session_builder import build_session

PRESCRIPTION_ENDPOINT = "/internal/model/prescriptions/build"
HEALTH_ENDPOINT = "/internal/health"
MAX_PRESCRIPTION_BYTES = 1_000_000


class ModelApiError(ValueError):
    def __init__(self, status, code, message):
        super().__init__(message)
        self.status, self.code = status, code


def number(value, name, *, positive=False):
    if type(value) not in (int, float) or not math.isfinite(value) or value < 0 or (positive and value == 0):
        raise ModelApiError(400, "INVALID_MODEL_INPUT", f"{name} must be a finite {'positive' if positive else 'non-negative'} number")
    return value


def half_up(value):
    return int(Decimal(str(value)).quantize(Decimal("1"), rounding=ROUND_HALF_UP))


def _seconds(segments):
    exact = [segment.minutes * 60 for segment in segments]
    total = half_up(sum(exact))
    seconds = [max(1, math.floor(value)) for value in exact]
    if total < len(seconds):
        raise ModelApiError(422, "PRESCRIPTION_UNAVAILABLE", "Calculated segments are too short")
    # Preserve the rounded total duration, including repeated interval segments.
    while sum(seconds) < total:
        index = max(range(len(seconds)), key=lambda i: (exact[i] - seconds[i], -i))
        seconds[index] += 1
    while sum(seconds) > total:
        index = max((i for i in range(len(seconds)) if seconds[i] > 1),
                    key=lambda i: (seconds[i] - exact[i], -i))
        seconds[index] -= 1
    return seconds


def build_prescription(request):
    required = {"request_id", "user_id", "requested_zone", "available_min", "profile", "runner_state"}
    if not isinstance(request, dict) or set(request) != required:
        raise ModelApiError(400, "INVALID_MODEL_INPUT", "Prescription request fields differ from the contract")
    try:
        UUID(request["request_id"])
    except (ValueError, TypeError, AttributeError):
        raise ModelApiError(400, "INVALID_MODEL_INPUT", "request_id must be a UUID") from None
    uid, minutes = request["user_id"], request["available_min"]
    if type(uid) is not int or uid < 1 or type(minutes) is not int or not 1 <= minutes <= 240:
        raise ModelApiError(400, "INVALID_MODEL_INPUT", "Positive user_id and 1..240 whole minutes required")
    try:
        zone = Zone(request["requested_zone"])
    except (ValueError, TypeError):
        raise ModelApiError(400, "INVALID_MODEL_INPUT", "requested_zone must be Z1..Z5") from None
    profile = request["profile"]
    if not isinstance(profile, dict) or set(profile) != {"birth_year", "height_cm", "weight_kg", "heart_rate_consent"}:
        raise ModelApiError(400, "INVALID_MODEL_INPUT", "Profile fields differ from the contract")
    if type(profile["birth_year"]) is not int or not 1 <= profile["birth_year"] <= 9999:
        raise ModelApiError(400, "INVALID_MODEL_INPUT", "birth_year must be a calendar year")
    number(profile["height_cm"], "height_cm", positive=True)
    number(profile["weight_kg"], "weight_kg", positive=True)
    if type(profile["heart_rate_consent"]) is not bool:
        raise ModelApiError(400, "INVALID_MODEL_INPUT", "heart_rate_consent must be boolean")
    if not profile["heart_rate_consent"]:
        raise ModelApiError(422, "HEART_RATE_CONSENT_REQUIRED", "Current service policy requires heart-rate consent")
    source = request["runner_state"]
    needed = {"vdot", "hrmax", "longest_30d_km", "weekly_km_prev", "weekly_km_cur", "confidence"}
    if not isinstance(source, dict) or not needed <= source.keys():
        raise ModelApiError(422, "RUNNER_STATE_NOT_READY", "Stored runner state is incomplete for prescription calculation")
    if "user_id" in source and str(source["user_id"]) != str(uid):
        raise ModelApiError(400, "STATE_OWNER_MISMATCH", "Runner state belongs to a different user")
    values = {key: number(source[key], key, positive=key in ("vdot", "hrmax"))
              for key in needed - {"confidence"}}
    if type(source["hrmax"]) is not int:
        raise ModelApiError(400, "INVALID_MODEL_INPUT", "hrmax must be an integer")
    try:
        confidence = Confidence(source["confidence"])
    except (ValueError, TypeError):
        raise ModelApiError(400, "INVALID_MODEL_INPUT", "Unknown confidence") from None
    # Only these fields are consumed by build_session. No unobserved fitness or
    # training history is guessed; all calculation inputs must be supplied.
    state = RunnerState(user_id=str(uid), vdot=values["vdot"], vdot_band=(values["vdot"], values["vdot"]),
                        vdot_calib=values["vdot"], hrmax_pred=values["hrmax"], hrmax=source["hrmax"],
                        longest_30d_km=values["longest_30d_km"], weekly_km_prev=values["weekly_km_prev"],
                        weekly_km_cur=values["weekly_km_cur"], confidence=confidence)
    try:
        plan = build_session(minutes, zone, state)
        if not plan.segments or not math.isfinite(plan.dist_km) or plan.dist_km <= 0:
            raise ValueError("Empty plan")
        seconds = _seconds(plan.segments)
        if sum(seconds) > minutes * 60:
            raise ValueError("Plan exceeds requested time")
        segments = [dict(segment_no=i, segment_type=s.label.upper(), duration_s=seconds[i],
                         target_pace_sec_per_km=half_up(s.pace_sec_km), target_hr_bpm=s.hr_bpm)
                    for i, s in enumerate(plan.segments)]
        if any(s["target_pace_sec_per_km"] < 1 for s in segments):
            raise ValueError("Invalid target pace")
    except (ValueError, OverflowError, ZeroDivisionError):
        raise ModelApiError(422, "PRESCRIPTION_UNAVAILABLE", "Cannot build a valid plan from the supplied state") from None
    return {"data": dict(requested_zone=plan.requested_zone.value, built_zone=plan.zone.value,
                         available_min=minutes, target_distance_m=half_up(plan.dist_km * 1000),
                         capped=plan.capped, flags=list(plan.flags), segments=segments,
                         model_context=json_ready(asdict(plan)))}
