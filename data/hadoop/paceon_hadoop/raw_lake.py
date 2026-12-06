"""Immutable HDFS publication and sequence-completeness checks for run.raw v2."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Mapping, Sequence
from uuid import UUID

from paceon_contracts.raw_run import (
    InvalidRawRun,
    RawRunConflict,
    backend_batch,
    decode_event,
    mobile_batch_to_model_batch,
    validate_run_ended,
    validate_run_raw,
)
from paceon_contracts.summary import canonical, sha256


@dataclass(frozen=True)
class RawReadiness:
    ready: bool
    status: str
    expected_count: int
    received_count: int
    missing_ranges: tuple[tuple[int, int], ...]


def _uuid(value: str) -> str:
    try:
        return str(UUID(value))
    except (ValueError, AttributeError) as exc:
        raise InvalidRawRun("Invalid lake UUID") from exc


def object_path(event: Mapping[str, Any]) -> str:
    digest = sha256(canonical(event))
    return f"objects/{_uuid(event['run_id'])}/{_uuid(event['batch_id'])}-{digest}.json"


def commit_path(event: Mapping[str, Any]) -> str:
    return f"commits/{_uuid(event['run_id'])}/{_uuid(event['batch_id'])}.json"


def _ranges(values: Sequence[int]) -> tuple[tuple[int, int], ...]:
    if not values:
        return ()
    result: list[tuple[int, int]] = []
    start = previous = values[0]
    for value in values[1:]:
        if value != previous + 1:
            result.append((start, previous))
            start = value
        previous = value
    result.append((start, previous))
    return tuple(result)


class RawRunLake:
    """One immutable object per backend-published batch and a commit manifest.

    Kafka offsets may be committed only after ``ingest`` returns.  An object
    without a manifest is ignored after a crash; replay publishes or verifies
    the same object and then completes the manifest.
    """

    def __init__(self, store):
        self.store = store

    def ingest(self, event: Mapping[str, Any]) -> str:
        validate_run_raw(event)
        identity = canonical({
            "run_id": event["run_id"],
            "run_session_id": event["run_session_id"],
            "user_id": event["user_id"],
        })
        owner = f"owners/{_uuid(event['run_id'])}.json"
        if not self.store.publish(owner, identity) and self.store.read(owner) != identity:
            raise RawRunConflict("run_id is already bound to another session or user")

        commit = commit_path(event)
        try:
            stored, _ = self.read_commit(commit)
        except FileNotFoundError:
            pass
        else:
            if canonical(stored) != canonical(event):
                raise RawRunConflict("Same run_id/batch_id has different content")
            return "duplicate"

        payload = canonical(event)
        path = object_path(event)
        if not self.store.publish(path, payload) and self.store.read(path) != payload:
            raise RawRunConflict("Immutable raw object differs")
        if sha256(self.store.read(path)) != sha256(payload):
            raise OSError("Raw object readback checksum mismatch")
        manifest = {
            "version": 2,
            "run_id": event["run_id"],
            "run_session_id": event["run_session_id"],
            "user_id": event["user_id"],
            "batch_id": event["batch_id"],
            "sequence_start": event["sequence_start"],
            "sequence_end": event["sequence_end"],
            "sample_count": event["sample_count"],
            "object_path": path,
            "object_sha256": sha256(payload),
        }
        encoded = canonical(manifest)
        if not self.store.publish(commit, encoded):
            stored, _ = self.read_commit(commit)
            if canonical(stored) != canonical(event):
                raise RawRunConflict("Concurrent batch publication differs")
            return "duplicate"
        return "stored"

    def read_commit(self, path: str) -> tuple[Mapping[str, Any], Mapping[str, Any]]:
        manifest = decode_event(self.store.read(path))
        required = {
            "version", "run_id", "run_session_id", "user_id", "batch_id",
            "sequence_start", "sequence_end", "sample_count", "object_path", "object_sha256",
        }
        if set(manifest) != required or manifest["version"] != 2:
            raise ValueError("Invalid raw commit manifest")
        expected_commit = f"commits/{_uuid(manifest['run_id'])}/{_uuid(manifest['batch_id'])}.json"
        expected_object = (
            f"objects/{_uuid(manifest['run_id'])}/{_uuid(manifest['batch_id'])}-{manifest['object_sha256']}.json"
        )
        if path != expected_commit or manifest["object_path"] != expected_object:
            raise ValueError("Raw manifest path mismatch")
        payload = self.store.read(expected_object)
        if sha256(payload) != manifest["object_sha256"]:
            raise ValueError("Raw payload checksum mismatch")
        event = validate_run_raw(decode_event(payload))
        if (
            event["run_id"] != manifest["run_id"]
            or event["run_session_id"] != manifest["run_session_id"]
            or event["user_id"] != manifest["user_id"]
            or event["batch_id"] != manifest["batch_id"]
            or event["sequence_start"] != manifest["sequence_start"]
            or event["sequence_end"] != manifest["sequence_end"]
            or event["sample_count"] != manifest["sample_count"]
            or object_path(event) != expected_object
        ):
            raise ValueError("Raw manifest projection mismatch")
        owner = canonical({
            "run_id": event["run_id"],
            "run_session_id": event["run_session_id"],
            "user_id": event["user_id"],
        })
        if self.store.read(f"owners/{_uuid(event['run_id'])}.json") != owner:
            raise RawRunConflict("Raw owner binding differs")
        return event, manifest

    def snapshot_run(self, run_id: str) -> list[Mapping[str, Any]]:
        identifier = _uuid(run_id)
        names = [name for name in self.store.list(f"commits/{identifier}") if name.endswith(".json")]
        events = [self.read_commit(f"commits/{identifier}/{name}")[0] for name in names]
        return sorted(events, key=lambda event: (
            event["sequence_start"], event["sequence_end"], event["batch_id"]
        ))

    def readiness(self, ended: Mapping[str, Any]) -> RawReadiness:
        validate_run_ended(ended)
        events = self.snapshot_run(ended["run_id"])
        return self._readiness(ended, events)[0]

    def readiness_for_snapshot(self, ended, events) -> RawReadiness:
        """Check a trusted, pinned batch snapshot without listing newer lake commits."""
        validate_run_ended(ended)
        if any(event['run_id'] != ended['run_id'] for event in events):
            raise RawRunConflict('Snapshot contains another run')
        return self._readiness(ended, events)[0]

    def _readiness(self, ended: Mapping[str, Any], events: Sequence[Mapping[str, Any]]) -> tuple[
        RawReadiness, dict[int, Mapping[str, Any]]
    ]:
        by_sequence: dict[int, bytes] = {}
        messages: dict[int, Mapping[str, Any]] = {}
        for event in events:
            if event["user_id"] != ended["user_id"]:
                raise RawRunConflict("run.ended user does not match raw owner")
            model_batch = mobile_batch_to_model_batch(backend_batch(event))
            for message in model_batch["messages"]:
                sequence = message["sequence"]
                encoded = canonical(message)
                previous = by_sequence.setdefault(sequence, encoded)
                if previous != encoded:
                    raise RawRunConflict(f"Sequence {sequence} has conflicting messages")
                messages.setdefault(sequence, message)

        expected_count = ended["total_sample_count"]
        if expected_count == 0:
            return (RawReadiness(not by_sequence, "READY" if not by_sequence else "SEQUENCE_MISMATCH", 0,
                                 len(by_sequence), ()), messages)
        first = ended["last_sequence"] - expected_count + 1
        if first < 0:
            raise InvalidRawRun("End metadata implies a negative first sequence")
        expected = set(range(first, ended["last_sequence"] + 1))
        missing = sorted(expected - set(by_sequence))
        extras = set(by_sequence) - expected
        # Extra sequences are a terminal contract mismatch even if an expected
        # sequence is also missing; waiting cannot make this input valid.
        if extras or len(by_sequence) > expected_count:
            return RawReadiness(False, "SEQUENCE_MISMATCH", expected_count, len(by_sequence), ()), messages
        if missing:
            return RawReadiness(False, "WAITING_RAW", expected_count, len(by_sequence), _ranges(missing)), messages
        if len(by_sequence) != expected_count:
            return RawReadiness(False, "SEQUENCE_MISMATCH", expected_count, len(by_sequence), ()), messages
        return RawReadiness(True, "READY", expected_count, len(by_sequence), ()), messages

    def assembled_messages(self, ended: Mapping[str, Any]) -> list[Mapping[str, Any]]:
        validate_run_ended(ended)
        events = self.snapshot_run(ended["run_id"])
        status, messages_by_sequence = self._readiness(ended, events)
        if not status.ready:
            raise FileNotFoundError(f"Raw input is not complete: {status.status} {status.missing_ranges}")
        return [messages_by_sequence[sequence] for sequence in sorted(messages_by_sequence)]
