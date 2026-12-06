"""Validate a complete, immutable backend summary revision; no model inference."""

import hashlib
import json
import re
from datetime import datetime, timezone
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker

MAX_EVENT_BYTES = 900_000
SCHEMA = json.loads(Path(__file__).with_name("run.summary.v1.schema.json").read_text(encoding="utf-8"))
VALIDATOR = Draft202012Validator(SCHEMA, format_checker=FormatChecker())


class InvalidSummary(ValueError):
    pass


class SummaryConflict(ValueError):
    pass


def canonical(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False).encode("utf-8")


def sha256(value):
    return hashlib.sha256(value).hexdigest()


def decode(payload):
    def pairs(items):
        result = {}
        for key, value in items:
            if key in result:
                raise InvalidSummary("Duplicate JSON property")
            result[key] = value
        return result

    def reject(_):
        raise InvalidSummary("Non-finite number")

    try:
        return json.loads(payload.decode("utf-8"), object_pairs_hook=pairs, parse_constant=reject)
    except (UnicodeError, ValueError, RecursionError) as exc:
        raise InvalidSummary("Invalid JSON") from exc


def instant(value):
    if not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]+)?(?:Z|[+-][0-9]{2}:[0-9]{2})", value):
        raise InvalidSummary("Timestamp must use ISO date/time with an explicit offset")
    parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise InvalidSummary("Timestamp must include an explicit UTC offset")
    return parsed.astimezone(timezone.utc)


def validate(event, key=None):
    if isinstance(event, dict) and event.get("schema_version") == 2:
        from .app_result import validate_event
        return validate_event(event, key)
    if not VALIDATOR.is_valid(event):
        raise InvalidSummary("Event does not match run.summary.v1")
    body = canonical(event)
    if len(body) > MAX_EVENT_BYTES:
        raise InvalidSummary("Summary exceeds transport size limit")
    session, summary = event["session"], event["summary"]
    # JSON Schema accepts 1.0 as an integer; the transport baseline requires
    # integer lexical values so IDs/revisions never reach integer paths as floats.
    integers = [event["schema_version"], event["revision"], session["id"], session["user_id"],
                summary["distance_m"], summary["total_time_s"], summary["moving_time_s"]]
    integers.extend(s[key] for s in event["splits"] for key in s)
    integers.extend(value for value in (summary["avg_pace_sec_per_km"],) if value is not None)
    if event["heart_rate_summary"] is not None:
        integers.extend(value for value in event["heart_rate_summary"].values() if value is not None)
    if any(type(value) is not int for value in integers):
        raise InvalidSummary("ERD integer fields require JSON integers, not floats")
    try:
        times = [instant(value) for value in (session["started_at"], session["ended_at"],
                                              summary["confirmed_at"], event["emitted_at"])]
    except (ValueError, OverflowError) as exc:
        raise InvalidSummary("Invalid offset timestamp") from exc
    if key is not None and key != session["session_uuid"].encode("ascii"):
        raise InvalidSummary("Kafka key must equal session_uuid")
    if times[1] < times[0]:
        raise InvalidSummary("Session ends before it starts")
    if summary["moving_time_s"] > summary["total_time_s"]:
        raise InvalidSummary("Moving time exceeds total time")
    indexes = [s["split_no"] for s in event["splits"]]
    if len(indexes) != len(set(indexes)):
        raise InvalidSummary("Duplicate split_no")
    return event


def flat_row(event):
    validate(event)
    if event["schema_version"] == 2:
        from .app_result import flat_row as app_flat_row
        return app_flat_row(event)
    session, summary = event["session"], event["summary"]
    return {
        "session_uuid": session["session_uuid"], "run_session_id": session["id"],
        "user_id": session["user_id"], "revision": event["revision"],
        "run_type": session["run_type"], "started_at": instant(session["started_at"]).isoformat(),
        "is_valid": summary["is_valid"], "distance_m": summary["distance_m"],
        "moving_time_s": summary["moving_time_s"], "total_time_s": summary["total_time_s"],
        "payload_json": canonical(event).decode("utf-8"),
    }
