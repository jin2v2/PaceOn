"""Reference backend boundary for the native Room toRunResult payload.

This is not an HTTP server. The caller supplies an authenticated, persisted
session binding and stable event metadata; retries must reuse that metadata.
"""

import argparse
import copy
import json
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker

from .summary import InvalidSummary, MAX_EVENT_BYTES, canonical, decode, instant


def schema(name):
    return json.loads(Path(__file__).with_name(name).read_text(encoding="utf-8"))


UPLOAD_SCHEMA = schema("app-result.upload.v1.schema.json")
EVENT_SCHEMA = schema("run.summary.v2.schema.json")
UPLOAD_VALIDATOR = Draft202012Validator(UPLOAD_SCHEMA)
EVENT_VALIDATOR = Draft202012Validator(EVENT_SCHEMA, format_checker=FormatChecker())


def bounded(value):
    try:
        if len(canonical(value)) > MAX_EVENT_BYTES:
            raise InvalidSummary("Payload exceeds transport limit")
    except (ValueError, OverflowError, TypeError) as exc:
        raise InvalidSummary("Payload must contain finite JSON values") from exc


def validate_upload(upload):
    bounded(upload)
    if not UPLOAD_VALIDATOR.is_valid(upload):
        raise InvalidSummary("Expected a final native toRunResult payload")
    if any(type(upload[name]) is not int for name in
           ("sequence", "measuredAtEpochMs", "activeDurationSeconds")):
        raise InvalidSummary("Native counters and timestamps require JSON integers")
    return upload


def validate_event(event, key=None):
    bounded(event)
    if not EVENT_VALIDATOR.is_valid(event):
        raise InvalidSummary("Event does not match run.summary.v2")
    upload = validate_upload(event["app_result"])
    session = event["session"]
    if any(type(value) is not int for value in
           (event["schema_version"], event["revision"], session["id"], session["user_id"])):
        raise InvalidSummary("Backend IDs and revision require JSON integers")
    if session["client_session_id"] != upload["sessionId"]:
        raise InvalidSummary("Native sessionId does not match backend binding")
    if key is not None and key != session["session_uuid"].encode("ascii"):
        raise InvalidSummary("Kafka key must equal backend session_uuid")
    try:
        instant(event["emitted_at"])
        start = instant(session["started_at"]) if session["started_at"] else None
        end = instant(session["ended_at"]) if session["ended_at"] else None
        if start is not None and end is not None and end < start:
            raise InvalidSummary("Session ends before it starts")
    except (ValueError, OverflowError) as exc:
        raise InvalidSummary("Invalid backend offset timestamp") from exc
    return event


def build_event(upload, binding, *, event_id, revision, emitted_at):
    """Convert without creating IDs, timestamps, missing metrics or DB verdicts."""
    validate_upload(upload)
    event = {"schema_version": 2, "event_id": event_id, "revision": revision,
             "emitted_at": emitted_at, "session": copy.deepcopy(binding),
             "app_result": copy.deepcopy(upload)}
    return validate_event(event)


def flat_row(event):
    validate_event(event)
    session, upload = event["session"], event["app_result"]
    pace = upload["averagePaceMillisPerKilometer"]
    return {
        "session_uuid": session["session_uuid"], "run_session_id": session["id"],
        "user_id": session["user_id"], "revision": event["revision"],
        "run_type": session["run_type"],
        "started_at": instant(session["started_at"]).isoformat() if session["started_at"] else None,
        "distance_m": float(upload["distanceMeters"]),
        "active_duration_s": upload["activeDurationSeconds"],
        "avg_pace_sec_per_km": pace / 1000 if pace is not None else None,
        "avg_speed_mps": upload["averageSpeedMetersPerSecond"],
        "avg_hr_bpm": upload["averageHeartRateBpm"],
        "payload_json": canonical(event).decode("utf-8"),
    }


def main():
    parser = argparse.ArgumentParser(description="Validate native upload + trusted binding into Kafka v2 JSON; no publishing")
    parser.add_argument("input", type=Path, help="Array of {upload, binding, event_id, revision, emitted_at}")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    records = decode(args.input.read_bytes())
    if not isinstance(records, list):
        parser.error("Input must be an array")
    events = [build_event(**record) for record in records]
    args.output.write_text(json.dumps(events, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"validated_events": len(events), "published": False}))


if __name__ == "__main__":
    main()
