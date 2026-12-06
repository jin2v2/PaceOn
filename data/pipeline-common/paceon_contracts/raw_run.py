"""HTTP metrics contracts and the backend-owned Kafka ``run.raw`` adapter.

The backend embeds the accepted HTTP batch as ``raw_batch``.  Consumers verify
the trusted envelope and the embedded batch metadata before durable storage or
model conversion.
"""

from __future__ import annotations

import json
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Mapping, Sequence
from uuid import UUID

from jsonschema import Draft202012Validator, FormatChecker

from .summary import InvalidSummary, canonical, decode


class InvalidRawRun(ValueError):
    pass


class RawRunConflict(ValueError):
    pass


_ROOT = Path(__file__).parent


def _validator(name: str) -> Draft202012Validator:
    schema = json.loads((_ROOT / name).read_text(encoding="utf-8"))
    return Draft202012Validator(schema, format_checker=FormatChecker())


RUN_RAW_VALIDATOR = _validator("run.raw.v2.schema.json")
RUN_ENDED_VALIDATOR = _validator("run.ended.v2.schema.json")
RUN_REPROCESS_VALIDATOR = _validator("run.reprocess.v2.schema.json")
RUN_REPORT_READY_VALIDATOR = _validator("run.report.ready.v2.schema.json")
MOBILE_BATCH_VALIDATOR = _validator("run.metrics.batch.v2.schema.json")
MOBILE_STREAM_END_VALIDATOR = _validator("run.metrics.stream-ended.v2.schema.json")


def _uuid(value: Any, field: str) -> str:
    if not isinstance(value, str):
        raise InvalidRawRun(f"{field} must be a UUID string")
    try:
        parsed = UUID(value)
    except (ValueError, AttributeError) as exc:
        raise InvalidRawRun(f"{field} must be a UUID") from exc
    if str(parsed) != value.lower():
        raise InvalidRawRun(f"{field} must be a canonical UUID")
    return str(parsed)


def _uuid4(value: Any, field: str) -> str:
    parsed = _uuid(value, field)
    if UUID(parsed).version != 4:
        raise InvalidRawRun(f"{field} must be a UUID v4")
    return parsed


def _integer(value: Any, field: str, minimum: int = 0) -> int:
    if type(value) is not int or value < minimum:
        raise InvalidRawRun(f"{field} must be an integer >= {minimum}")
    return value


def _number(value: Any, field: str, minimum: float | None = None) -> float:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise InvalidRawRun(f"{field} must be numeric")
    converted = float(value)
    if minimum is not None and converted < minimum:
        raise InvalidRawRun(f"{field} must be >= {minimum}")
    return converted


def epoch_ms(value: Any, field: str) -> int:
    """Convert the real capture ISO timestamp (or an already-normalized epoch ms)."""
    if type(value) is int and value >= 0:
        return value
    if not isinstance(value, str):
        raise InvalidRawRun(f"{field} must be ISO date-time or epoch ms")
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError as exc:
        raise InvalidRawRun(f"{field} must be ISO date-time") from exc
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise InvalidRawRun(f"{field} must include an offset")
    return int(parsed.timestamp() * 1000)


def _iso(value: str, field: str) -> str:
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except (TypeError, ValueError) as exc:
        raise InvalidRawRun(f"{field} must be ISO date-time") from exc
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise InvalidRawRun(f"{field} must include an offset")
    return parsed.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")


def _validate(validator: Draft202012Validator, value: Any) -> None:
    errors = sorted(validator.iter_errors(value), key=lambda error: list(error.path))
    if errors:
        path = ".".join(str(item) for item in errors[0].path)
        raise InvalidRawRun(f"{path + ': ' if path else ''}{errors[0].message}")


def validate_mobile_batch(batch: Mapping[str, Any], *, run_id: str | None = None,
                          batch_id: str | None = None) -> Mapping[str, Any]:
    """Validate the final ``PUT /api/runs/{run_id}/batches/{batch_id}`` body.

    Sensor keys are required even when their values are null.  ``state`` is an
    opaque watch string as required by API v1.0; model-specific state support is
    checked later at the model boundary.
    """
    _validate(MOBILE_BATCH_VALIDATOR, batch)
    body_run_id = _uuid(batch.get("clientRunId"), "clientRunId")
    body_batch_id = _uuid(batch.get("batchId"), "batchId")
    if run_id is not None and _uuid(run_id, "run_id") != body_run_id:
        raise InvalidRawRun("Path run_id must equal clientRunId")
    if batch_id is not None and _uuid(batch_id, "batch_id") != body_batch_id:
        raise InvalidRawRun("Path batch_id must equal batchId")
    start = _integer(batch.get("sequenceStart"), "sequenceStart")
    end = _integer(batch.get("sequenceEnd"), "sequenceEnd")
    count = _integer(batch.get("sampleCount"), "sampleCount", 1)
    samples = batch.get("samples")
    if not isinstance(samples, list) or len(samples) != count:
        raise InvalidRawRun("sampleCount must equal samples length")
    sequences: list[int] = []
    for index, sample in enumerate(samples):
        sequence = _integer(sample["seq"], f"samples[{index}].seq")
        epoch_ms(sample["capturedAt"], f"samples[{index}].capturedAt")
        _mobile_heart(sample["heartRate"], index)
        _mobile_metric(sample["pace"], index, "secondsPerKm", "seconds_per_km", "sampledAt")
        _mobile_metric(sample["speed"], index, "metersPerSecond", "meters_per_second", "sampledAt")
        _mobile_metric(sample["distance"], index, "meters", "meters", "calculatedAt")
        _mobile_location(sample["location"], index)
        sequences.append(sequence)
    if sequences != list(range(start, end + 1)) or len(sequences) != count:
        raise InvalidRawRun("Batch sequences must be unique, ordered and contiguous")
    return batch


def validate_mobile_stream_end(marker: Mapping[str, Any], *, run_id: str | None = None) -> Mapping[str, Any]:
    """Validate final API v1.0 ``RUN_METRICS_STREAM_ENDED`` body."""
    _validate(MOBILE_STREAM_END_VALIDATOR, marker)
    body_run_id = _uuid(marker.get("clientRunId"), "clientRunId")
    if run_id is not None and _uuid(run_id, "run_id") != body_run_id:
        raise InvalidRawRun("Path run_id must equal clientRunId")
    count = _integer(marker["totalSampleCount"], "totalSampleCount")
    last = _integer(marker["lastSequence"], "lastSequence")
    if count > 0 and last + 1 < count:
        raise InvalidRawRun("totalSampleCount cannot fit before lastSequence")
    return marker


def _mobile_heart(value: Any, index: int) -> dict[str, Any] | None:
    if value is None:
        return None
    if not isinstance(value, Mapping) or "value" not in value or "sampledAt" not in value:
        raise InvalidRawRun(f"Invalid heartRate at index {index}")
    return {
        "value": _integer(value["value"], f"heartRate.value[{index}]"),
        "sampled_at_ms": epoch_ms(value["sampledAt"], f"heartRate.sampledAt[{index}]"),
        "status": value.get("measurementStatus", value.get("status")),
        "provider": value.get("provider"),
        "provider_status": value.get("providerStatus"),
    }


def _mobile_metric(value: Any, index: int, value_key: str, output_key: str, time_key: str) -> dict[str, Any] | None:
    if value is None:
        return None
    if not isinstance(value, Mapping) or value_key not in value or time_key not in value:
        raise InvalidRawRun(f"Invalid {value_key} measurement at index {index}")
    return {
        output_key: _number(value[value_key], f"{value_key}[{index}]", 0),
        "sampled_at_ms" if time_key == "sampledAt" else "calculated_at_ms": epoch_ms(
            value[time_key], f"{time_key}[{index}]"
        ),
    }


def _mobile_location(value: Any, index: int) -> dict[str, Any] | None:
    if value is None:
        return None
    required = {"latitude", "longitude", "sampledAt"}
    if not isinstance(value, Mapping) or not required.issubset(value):
        raise InvalidRawRun(f"Invalid location at index {index}")
    latitude = _number(value["latitude"], f"latitude[{index}]")
    longitude = _number(value["longitude"], f"longitude[{index}]")
    if not -90 <= latitude <= 90 or not -180 <= longitude <= 180:
        raise InvalidRawRun(f"Location outside coordinate range at index {index}")
    result = {
        "latitude": latitude,
        "longitude": longitude,
        "altitude_meters": value.get("altitudeMeters"),
        "bearing_degrees": value.get("bearingDegrees"),
        "horizontal_accuracy_meters": value.get("horizontalAccuracyMeters"),
        "vertical_accuracy_meters": value.get("verticalAccuracyMeters"),
        "sampled_at_ms": epoch_ms(value["sampledAt"], f"location.sampledAt[{index}]"),
    }
    for field in ("altitude_meters", "bearing_degrees", "horizontal_accuracy_meters", "vertical_accuracy_meters"):
        if result[field] is not None:
            result[field] = _number(result[field], f"location.{field}[{index}]", 0 if "accuracy" in field else None)
    return result


def mobile_batch_to_model_batch(batch: Mapping[str, Any]) -> dict[str, Any]:
    """Normalize an accepted HTTP batch for sequence assembly and modeling.

    This is a Kafka adapter, not an HTTP upload DTO.  Phone events use the
    separate final API endpoint and are deliberately absent here.
    """
    validate_mobile_batch(batch)
    messages = []
    for index, sample in enumerate(batch["samples"]):
        distance = _mobile_metric(sample.get("distance"), index, "meters", "meters", "calculatedAt")
        if distance is not None and sample.get("distance", {}).get("source") is not None:
            distance["source"] = str(sample["distance"]["source"]).upper()
        messages.append(
            {
                "sequence": sample["seq"],
                "sent_at_ms": epoch_ms(sample["capturedAt"], f"capturedAt[{index}]"),
                "state": sample["state"],
                "heart_rate": _mobile_heart(sample.get("heartRate"), index),
                "pace": _mobile_metric(sample.get("pace"), index, "secondsPerKm", "seconds_per_km", "sampledAt"),
                "speed": _mobile_metric(
                    sample.get("speed"), index, "metersPerSecond", "meters_per_second", "sampledAt"
                ),
                "distance": distance,
                "location": _mobile_location(sample.get("location"), index),
            }
        )
    return {
        "batch_id": batch["batchId"],
        "sequence_start": batch["sequenceStart"],
        "sequence_end": batch["sequenceEnd"],
        "messages": messages,
    }


def mobile_batch_to_run_raw_chunk(batch: Mapping[str, Any]) -> dict[str, Any]:
    """Compatibility adapter for callers that still consume the old model shape."""
    model_batch = mobile_batch_to_model_batch(batch)
    return {
        "chunk_id": model_batch["batch_id"],
        "seq_from": model_batch["sequence_start"],
        "seq_to": model_batch["sequence_end"],
        "messages": model_batch["messages"],
    }


def mobile_batch_to_upload(batch: Mapping[str, Any], phone_events: Sequence[Mapping[str, Any]] = ()) -> dict[str, Any]:
    """Compatibility alias for the old name; new code must use the Kafka name."""
    if phone_events:
        raise InvalidRawRun("Phone events must use their separate API and storage boundary")
    return mobile_batch_to_run_raw_chunk(batch)


def build_run_ended_from_stream_end(*, marker: Mapping[str, Any], user_id: int,
                                    ended_at: str, event_id: str,
                                    reason: str = "phone_ended") -> dict[str, Any]:
    """Add trusted backend metadata to the final HTTP end marker for Kafka v2."""
    validate_mobile_stream_end(marker)
    event = {
        "event_id": event_id,
        "event_version": 2,
        "run_id": marker["clientRunId"],
        "user_id": user_id,
        "ended_at": ended_at,
        "last_sequence": marker["lastSequence"],
        "total_sample_count": marker["totalSampleCount"],
        "reason": reason,
    }
    return dict(validate_run_ended(event))


def unpack_mobile_batches(run_id: str, batches: Sequence[Mapping[str, Any]], *,
                          last_sequence: int, total_sample_count: int) -> list[dict[str, Any]]:
    """Unwrap final HTTP batches into one ordered provisional Kafka/model stream.

    This adapter lets data and model tests consume the authoritative HTTP body
    without pretending that the Kafka envelope has already been approved.
    Identical sequence replays collapse; conflicting values and incomplete
    streams fail before model analysis.
    """
    identifier = _uuid(run_id, "run_id")
    last = _integer(last_sequence, "last_sequence")
    count = _integer(total_sample_count, "total_sample_count")
    if count == 0:
        if batches:
            raise InvalidRawRun("Zero-sample run cannot contain batches")
        return []
    first = last - count + 1
    if first < 0:
        raise InvalidRawRun("End metadata implies a negative first sequence")
    by_sequence: dict[int, dict[str, Any]] = {}
    for batch_index, batch in enumerate(batches):
        validate_mobile_batch(batch, run_id=identifier)
        model_batch = mobile_batch_to_model_batch(batch)
        for message in model_batch["messages"]:
            sequence = message["sequence"]
            copied = dict(message)
            previous = by_sequence.setdefault(sequence, copied)
            if canonical(previous) != canonical(copied):
                raise RawRunConflict(f"Sequence {sequence} has conflicting mobile samples")
    expected = set(range(first, last + 1))
    actual = set(by_sequence)
    if actual != expected:
        missing = sorted(expected - actual)
        extra = sorted(actual - expected)
        raise InvalidRawRun(f"Mobile sequence mismatch: missing={missing}, extra={extra}")
    return [by_sequence[sequence] for sequence in range(first, last + 1)]


def backend_batch(event: Mapping[str, Any]) -> Mapping[str, Any]:
    """Return and validate the HTTP batch embedded by the backend publisher."""
    batch = event.get("raw_batch")
    if not isinstance(batch, Mapping):
        raise InvalidRawRun("raw_batch must contain one JSON object")
    return validate_mobile_batch(batch, run_id=event["run_id"], batch_id=event["batch_id"])


def validate_run_raw(event: Mapping[str, Any], key: bytes | None = None) -> Mapping[str, Any]:
    errors = sorted(RUN_RAW_VALIDATOR.iter_errors(event), key=lambda error: list(error.path))
    if errors:
        raise InvalidRawRun(errors[0].message)
    for field in ("run_id", "batch_id"):
        _uuid(event[field], field)
    if key is not None and key != event["run_id"].encode("ascii"):
        raise InvalidRawRun("Kafka key must equal run_id")
    batch = backend_batch(event)
    if (batch["sequenceStart"] != event["sequence_start"]
            or batch["sequenceEnd"] != event["sequence_end"]
            or batch["sampleCount"] != event["sample_count"]):
        raise InvalidRawRun("run.raw metadata differs from raw_batch")
    if len(canonical(event)) > 5_000_000:
        raise InvalidRawRun("run.raw exceeds the agreed transport ceiling")
    return event


def build_run_raw(*, run_id: str, run_session_id: int, user_id: int,
                  batch: Mapping[str, Any], received_at: str) -> dict[str, Any]:
    """Build the payload emitted by the backend ``KafkaRunRawPublisher``."""
    _uuid4(run_id, "run_id")
    _integer(user_id, "user_id", 1)
    _integer(run_session_id, "run_session_id", 1)
    validate_mobile_batch(batch, run_id=run_id)
    event = {
        "run_id": run_id,
        "run_session_id": run_session_id,
        "user_id": user_id,
        "batch_id": batch["batchId"],
        "sequence_start": batch["sequenceStart"],
        "sequence_end": batch["sequenceEnd"],
        "sample_count": batch["sampleCount"],
        "raw_batch": dict(batch),
        "received_at": _iso(received_at, "received_at"),
    }
    return dict(validate_run_raw(event))


def validate_run_ended(event: Mapping[str, Any], key: bytes | None = None) -> Mapping[str, Any]:
    errors = sorted(RUN_ENDED_VALIDATOR.iter_errors(event), key=lambda error: list(error.path))
    if errors:
        raise InvalidRawRun(errors[0].message)
    for field in ("event_id", "run_id"):
        _uuid4(event[field], field)
    if key is not None and key != event["run_id"].encode("ascii"):
        raise InvalidRawRun("Kafka key must equal run_id")
    count, last = event["total_sample_count"], event["last_sequence"]
    if count > 0 and last + 1 < count:
        raise InvalidRawRun("total_sample_count cannot fit before last_sequence")
    return event


def validate_run_reprocess(event: Mapping[str, Any], key: bytes | None = None) -> Mapping[str, Any]:
    errors = sorted(RUN_REPROCESS_VALIDATOR.iter_errors(event), key=lambda error: list(error.path))
    if errors:
        raise InvalidRawRun(errors[0].message)
    for field in ("event_id", "run_id"):
        _uuid4(event[field], field)
    if key is not None and key != event["run_id"].encode("ascii"):
        raise InvalidRawRun("Kafka key must equal run_id")
    if event["reason"] == "algo_change" and not event.get("requested_algo_version"):
        raise InvalidRawRun("algo_change requires requested_algo_version")
    return event


def validate_run_report_ready(event: Mapping[str, Any], key: bytes | None = None) -> Mapping[str, Any]:
    errors = sorted(RUN_REPORT_READY_VALIDATOR.iter_errors(event), key=lambda error: list(error.path))
    if errors:
        raise InvalidRawRun(errors[0].message)
    for field in ("event_id", "run_id"):
        _uuid4(event[field], field)
    if key is not None and key != event["run_id"].encode("ascii"):
        raise InvalidRawRun("Kafka key must equal run_id")
    return event


def decode_event(payload: bytes) -> Mapping[str, Any]:
    try:
        value = decode(payload)
    except InvalidSummary as exc:
        raise InvalidRawRun(str(exc)) from exc
    if not isinstance(value, Mapping):
        raise InvalidRawRun("Event must be an object")
    return value


def to_model_messages(event: Mapping[str, Any]) -> list[dict[str, Any]]:
    """Convert a backend-published batch to the existing model contract."""
    validate_run_raw(event)
    model_batch = mobile_batch_to_model_batch(backend_batch(event))
    result: list[dict[str, Any]] = []
    for message in model_batch["messages"]:
        mapped: dict[str, Any] = {
            "sessionId": event["run_id"],
            "sequence": message["sequence"],
            "sentAt": message["sent_at_ms"],
            "state": message["state"],
        }
        if "heart_rate" in message:
            heart = message["heart_rate"]
            mapped["heartRate"] = None if heart is None else {
                "value": heart["value"], "sampledAt": heart["sampled_at_ms"], "status": heart.get("status")
            }
        if "pace" in message:
            pace = message["pace"]
            mapped["pace"] = None if pace is None else {
                "secondsPerKm": pace["seconds_per_km"], "sampledAt": pace["sampled_at_ms"]
            }
        if "speed" in message:
            speed = message["speed"]
            mapped["speed"] = None if speed is None else {
                "metersPerSecond": speed["meters_per_second"], "sampledAt": speed["sampled_at_ms"]
            }
        if "distance" in message:
            distance = message["distance"]
            mapped["distance"] = None if distance is None else {
                "meters": distance["meters"], "calculatedAt": distance["calculated_at_ms"],
                **({"source": distance["source"].lower()} if distance.get("source") else {}),
            }
        # Location is deliberately preserved in the lake event. The current model
        # does not consume coordinates, so it is not copied into its input DTO.
        result.append(mapped)
    return result
