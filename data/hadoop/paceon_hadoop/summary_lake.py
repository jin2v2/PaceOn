"""Immutable per-session revisions, published only by verified commit manifests."""

import pyarrow as pa
import pyarrow.parquet as pq

from paceon_contracts.summary import canonical, decode, flat_row, sha256, validate, SummaryConflict, InvalidSummary

PARQUET_SCHEMA = pa.schema([
    ("session_uuid", pa.string()), ("run_session_id", pa.int64()), ("user_id", pa.int32()),
    ("revision", pa.int32()), ("run_type", pa.string()), ("started_at", pa.string()),
    ("is_valid", pa.bool_()), ("distance_m", pa.int64()), ("moving_time_s", pa.int64()),
    ("total_time_s", pa.int64()), ("payload_json", pa.string()),
])

APP_PARQUET_SCHEMA = pa.schema([
    ("session_uuid", pa.string()), ("run_session_id", pa.int64()), ("user_id", pa.int32()),
    ("revision", pa.int32()), ("run_type", pa.string()), ("started_at", pa.string()),
    ("distance_m", pa.float64()), ("active_duration_s", pa.int64()),
    ("avg_pace_sec_per_km", pa.float64()), ("avg_speed_mps", pa.float64()),
    ("avg_hr_bpm", pa.float64()), ("payload_json", pa.string()),
])
SCHEMAS = {1: PARQUET_SCHEMA, 2: APP_PARQUET_SCHEMA}


def session_identity(event):
    fields = ("session_uuid", "id", "user_id")
    if event["schema_version"] == 2:
        fields += ("client_session_id",)
    return {name: event["session"][name] for name in fields}


def manifest_path(event):
    return f"commits/{event['session']['session_uuid']}_r{event['revision']:010d}.json"


def object_path(event):
    return f"objects/{event['session']['session_uuid']}/r{event['revision']}-{sha256(canonical(event))}.parquet"


class SummaryLake:
    def __init__(self, store, contract_version=None):
        self.store = store
        self.contract_version = contract_version

    def ingest(self, event):
        validate(event)
        if self.contract_version is not None and event["schema_version"] != self.contract_version:
            raise InvalidSummary("Unexpected contract version for this lake")
        session = event["session"]
        identity = session_identity(event)
        # Lock both external and internal identities so they cannot silently diverge.
        for name in (f"owners/uuid-{session['session_uuid']}.json", f"owners/id-{session['id']}.json"):
            if not self.store.publish(name, canonical(identity)):
                if self.store.read(name) != canonical(identity):
                    raise SummaryConflict("Session identity changed")
        commit = manifest_path(event)
        if commit.rsplit("/", 1)[1] in self.store.list("commits"):
            existing, _ = self.read_commit(commit)
            if canonical(existing) != canonical(event):
                raise SummaryConflict("Same session/revision has a different payload")
            return "duplicate"
        buffer = pa.BufferOutputStream()
        pq.write_table(pa.Table.from_pylist([flat_row(event)], schema=SCHEMAS[event["schema_version"]]), buffer, compression="zstd")
        data = buffer.getvalue().to_pybytes()
        path = object_path(event)
        if not self.store.publish(path, data) and self.store.read(path) != data:
            raise SummaryConflict("Existing immutable Parquet differs")
        stored = self.store.read(path)
        if sha256(stored) != sha256(data):
            raise OSError("Parquet readback checksum mismatch")
        manifest = {"version": event["schema_version"], "parquet_path": path, "parquet_sha256": sha256(data),
                    "payload_sha256": sha256(canonical(event)), "session_uuid": session["session_uuid"],
                    "revision": event["revision"]}
        if not self.store.publish(commit, canonical(manifest)):
            existing, _ = self.read_commit(commit)
            if canonical(existing) != canonical(event):
                raise SummaryConflict("Concurrent session/revision conflict")
            return "duplicate"
        return "stored"

    def read_commit(self, path):
        manifest = decode(self.store.read(path))
        if type(manifest["version"]) is not int or manifest["version"] not in SCHEMAS:
            raise ValueError("Unsupported manifest")
        # Reconstruct the allowed object namespace before any read.
        from uuid import UUID
        identifier = str(UUID(manifest["session_uuid"]))
        revision = manifest["revision"]
        checksum = manifest["payload_sha256"]
        if type(revision) is not int or revision < 1 or len(checksum) != 64 or any(c not in "0123456789abcdef" for c in checksum):
            raise ValueError("Invalid manifest identity")
        expected_path = f"objects/{identifier}/r{revision}-{checksum}.parquet"
        if manifest["parquet_path"] != expected_path or path != f"commits/{identifier}_r{revision:010d}.json":
            raise ValueError("Manifest path mismatch")
        data = self.store.read(expected_path)
        if sha256(data) != manifest["parquet_sha256"]:
            raise ValueError("Stored Parquet checksum mismatch")
        table = pq.ParquetFile(pa.BufferReader(data)).read()
        if not table.schema.equals(SCHEMAS[manifest["version"]]) or table.num_rows != 1:
            raise ValueError("Unexpected summary Parquet schema")
        row = table.to_pylist()[0]
        event = validate(decode(row["payload_json"].encode("utf-8")))
        if event["schema_version"] != manifest["version"]:
            raise ValueError("Manifest and event contract versions differ")
        if row != flat_row(event) or sha256(canonical(event)) != checksum or manifest_path(event) != path:
            raise ValueError("Summary and projected columns differ")
        identity = session_identity(event)
        for name in (f"owners/uuid-{identifier}.json", f"owners/id-{identity['id']}.json"):
            if self.store.read(name) != canonical(identity):
                raise SummaryConflict("Committed identity mismatch")
        return event, manifest

    def snapshot(self):
        # List once: commits arriving later belong to the next batch snapshot.
        paths = ["commits/" + name for name in self.store.list("commits") if name.endswith(".json")]
        entries = [self.read_commit(path) for path in paths]
        manifests = [manifest for _, manifest in entries]
        fingerprint = sha256(canonical(sorted((m["session_uuid"], m["revision"], m["payload_sha256"]) for m in manifests)))
        return entries, fingerprint
