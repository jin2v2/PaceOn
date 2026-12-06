"""Service snake_case run.raw messages -> existing pure watch adapter."""

from __future__ import annotations

from copy import deepcopy
from typing import Any, Mapping, Sequence

from .adapter_watch import SessionMeta, adapt_watch_stream
from .config import DEFAULT_CONFIG, Config
from .schemas import RunRecord


class RawBatchAdapterError(ValueError):
    """A committed run.raw batch set cannot form one complete model stream."""


def _sequence(value: Any, field: str) -> int:
    if type(value) is not int or value < 0:
        raise RawBatchAdapterError(f"{field} must be a non-negative integer")
    return value


def unpack_run_raw_batches(run_id: str, batches: Sequence[Mapping[str, Any]], *,
                           last_sequence: int, total_sample_count: int) -> list[dict[str, Any]]:
    """Flatten validated HDFS run.raw chunks into one ordered model input.

    Kafka may deliver a chunk more than once, and chunk ranges may overlap.
    Identical samples are collapsed by sequence; conflicting samples, gaps,
    foreign runs and an end-marker mismatch are rejected before model code runs.
    """
    if not isinstance(run_id, str) or not run_id:
        raise RawBatchAdapterError("run_id is required")
    last = _sequence(last_sequence, "last_sequence")
    count = _sequence(total_sample_count, "total_sample_count")
    if count == 0:
        if batches:
            raise RawBatchAdapterError("Zero-sample run cannot contain raw batches")
        return []
    first = last - count + 1
    if first < 0:
        raise RawBatchAdapterError("End metadata implies a negative first sequence")
    if not batches:
        raise RawBatchAdapterError("No run.raw batches were provided")

    user_id: Any = None
    by_sequence: dict[int, dict[str, Any]] = {}
    for batch_index, batch in enumerate(batches):
        if not isinstance(batch, Mapping) or batch.get("event_version") != 2:
            raise RawBatchAdapterError(f"Invalid run.raw batch at index {batch_index}")
        if batch.get("run_id") != run_id:
            raise RawBatchAdapterError("run.raw batch belongs to another run")
        if type(batch.get("user_id")) is not int or batch["user_id"] < 1:
            raise RawBatchAdapterError("run.raw batch requires a positive integer user_id")
        if user_id is None:
            user_id = batch.get("user_id")
        elif batch.get("user_id") != user_id:
            raise RawBatchAdapterError("run.raw batches contain different users")
        seq_from = _sequence(batch.get("seq_from"), f"batches[{batch_index}].seq_from")
        seq_to = _sequence(batch.get("seq_to"), f"batches[{batch_index}].seq_to")
        messages = batch.get("messages")
        if not isinstance(messages, list) or not messages:
            raise RawBatchAdapterError(f"batches[{batch_index}].messages must be a non-empty list")
        sequences = [
            _sequence(
                message.get("sequence") if isinstance(message, Mapping) else None,
                f"batches[{batch_index}].messages.sequence",
            )
            for message in messages
        ]
        if sequences != list(range(seq_from, seq_to + 1)):
            raise RawBatchAdapterError("Batch messages do not exactly cover seq_from..seq_to")
        for sequence, message in zip(sequences, messages):
            copied = deepcopy(dict(message))
            previous = by_sequence.setdefault(sequence, copied)
            if previous != copied:
                raise RawBatchAdapterError(f"Sequence {sequence} has conflicting batch values")

    expected = set(range(first, last + 1))
    actual = set(by_sequence)
    if actual != expected:
        missing = sorted(expected - actual)
        extra = sorted(actual - expected)
        raise RawBatchAdapterError(f"Batch sequence mismatch: missing={missing}, extra={extra}")
    return [by_sequence[sequence] for sequence in range(first, last + 1)]


def _measurement(value: Any, value_input: str, value_output: str, time_input: str, time_output: str):
    if value is None:
        return None
    return {value_output: value[value_input], time_output: value[time_input]}


def service_message(run_id: str, message: Mapping[str, Any]) -> dict[str, Any]:
    mapped: dict[str, Any] = {
        "sessionId": run_id,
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
        mapped["pace"] = _measurement(message["pace"], "seconds_per_km", "secondsPerKm",
                                       "sampled_at_ms", "sampledAt")
    if "speed" in message:
        mapped["speed"] = _measurement(message["speed"], "meters_per_second", "metersPerSecond",
                                        "sampled_at_ms", "sampledAt")
    if "distance" in message:
        distance = message["distance"]
        mapped["distance"] = None if distance is None else {
            "meters": distance["meters"], "calculatedAt": distance["calculated_at_ms"],
            **({"source": distance["source"].lower()} if distance.get("source") else {}),
        }
    return mapped


def adapt_run_raw_messages(run_id: str, messages: Sequence[Mapping[str, Any]], meta: SessionMeta,
                           phone_events: Sequence[Mapping[str, Any]] = (),
                           cfg: Config = DEFAULT_CONFIG) -> RunRecord:
    """Build a model RunRecord after the lake has proved sequence completeness."""
    if not messages:
        raise ValueError("run.raw message list is empty")
    sequences = [message["sequence"] for message in messages]
    if len(sequences) != len(set(sequences)):
        raise ValueError("run.raw contains duplicate sequences")
    return adapt_watch_stream(
        [service_message(run_id, message) for message in messages], meta, phone_events=phone_events, cfg=cfg
    )


def adapt_run_raw_batches(run_id: str, batches: Sequence[Mapping[str, Any]], meta: SessionMeta, *,
                          last_sequence: int, total_sample_count: int,
                          phone_events: Sequence[Mapping[str, Any]] = (),
                          cfg: Config = DEFAULT_CONFIG) -> RunRecord:
    """Unpack committed batches and invoke the existing watch-stream adapter."""
    messages = unpack_run_raw_batches(
        run_id, batches, last_sequence=last_sequence, total_sample_count=total_sample_count
    )
    if not messages:
        raise RawBatchAdapterError("A zero-sample run cannot be analyzed")
    return adapt_run_raw_messages(run_id, messages, meta, phone_events=phone_events, cfg=cfg)
