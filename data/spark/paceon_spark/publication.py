"""Full-snapshot job identity and atomic publication, independent of Spark execution."""

from datetime import timedelta
import re
from zoneinfo import ZoneInfo

import pyarrow as pa
import pyarrow.parquet as pq

from paceon_contracts.summary import canonical, decode, instant, sha256

JOB_VERSION = 3


def plan_batch(entries, fingerprint, timezone, contract_version):
    zone = ZoneInfo(timezone)
    if contract_version not in (1, 2) or any(e["schema_version"] != contract_version for e, _ in entries):
        raise ValueError("Use a separate lake root for each contract version")
    latest = {}
    for event, _ in entries:
        key = event["session"]["session_uuid"]
        if key not in latest or event["revision"] > latest[key]["revision"]:
            latest[key] = event
    weeks = []
    undated = 0
    for event in latest.values():
        start = event["session"]["started_at"]
        if start is None:
            undated += 1
        else:
            date = instant(start).astimezone(zone).date()
            weeks.append((date - timedelta(days=date.weekday())).isoformat())
    identity = {"job_version": JOB_VERSION, "contract_version": contract_version,
                "timezone": timezone, "week_rule": "monday_00:00_half_open",
                "mode": "full_snapshot", "input_fingerprint": fingerprint}
    key = sha256(canonical(identity))
    return {**identity, "job_key": key, "input_revisions": len(entries),
            "latest_sessions": len(latest), "undated_sessions": undated,
            "first_week": min(weeks) if weeks else None, "last_week": max(weeks) if weeks else None,
            "input_manifest_paths": sorted(f"commits/{m['session_uuid']}_r{m['revision']:010d}.json" for _, m in entries)}


def _parquet_rows(store, path, size):
    if size < 12:
        raise ValueError("Truncated Parquet output")
    trailer = store.read_range(path, size - 8, 8)
    if len(trailer) != 8 or trailer[4:] != b"PAR1":
        raise ValueError("Invalid Parquet trailer")
    metadata_size = int.from_bytes(trailer[:4], "little")
    if metadata_size < 1 or metadata_size > size - 12:
        raise ValueError("Invalid Parquet metadata length")
    metadata = store.read_range(path, size - 8 - metadata_size, metadata_size)
    if len(metadata) != metadata_size:
        raise ValueError("Truncated Parquet metadata")
    # PyArrow only needs the footer to validate schema/row groups and count rows.
    footer_only = b"PAR1" + metadata + trailer
    return pq.ParquetFile(pa.BufferReader(footer_only)).metadata.num_rows


def output_inventory(store, output):
    store.file_status(output + "/_SUCCESS")
    files = []
    rows = 0
    for name in store.list(output):
        if name.endswith(".parquet"):
            if not re.fullmatch(r"[A-Za-z0-9_.-]+\.parquet", name):
                raise ValueError("Invalid output filename")
            path = output + "/" + name
            status = store.file_status(path)
            checksum = store.checksum(path)
            rows += _parquet_rows(store, path, status["bytes"])
            files.append({"name": name, "bytes": status["bytes"],
                          "checksum_algorithm": checksum["algorithm"], "checksum": checksum["value"]})
    if not files:
        raise ValueError("Spark output contains no Parquet files")
    return sorted(files, key=lambda item: item["name"]), rows


def _read_commit(store, plan):
    commit = f"weekly-commits/{plan['job_key']}.json"
    try:
        raw = store.read(commit)
    except FileNotFoundError:
        return commit, None
    manifest = decode(raw)
    if not isinstance(manifest, dict) or any(manifest.get(key) != value for key, value in plan.items()):
        raise ValueError("Weekly commit does not match requested snapshot")
    expected_fields = set(plan) | {"output_path", "format", "files", "rows"}
    if set(manifest) != expected_fields or manifest["format"] != "parquet":
        raise ValueError("Invalid weekly commit fields")
    if not re.fullmatch(r"weekly/" + plan["job_key"] + r"/[0-9a-f]{32}", manifest["output_path"]):
        raise ValueError("Weekly commit points outside its job namespace")
    return commit, manifest


def committed_result(store, plan):
    commit, manifest = _read_commit(store, plan)
    if manifest is None:
        return None
    files, rows = output_inventory(store, manifest["output_path"])
    if files != manifest["files"] or type(manifest["rows"]) is not int or rows != manifest["rows"]:
        raise ValueError("Weekly output readback mismatch")
    return {**manifest, "output_manifest": commit}


def publish_result(store, plan, output):
    if not re.fullmatch(r"weekly/" + plan["job_key"] + r"/[0-9a-f]{32}", output):
        raise ValueError("Invalid weekly attempt path")
    files, rows = output_inventory(store, output)
    manifest = {**plan, "output_path": output, "format": "parquet", "files": files, "rows": rows}
    commit = f"weekly-commits/{plan['job_key']}.json"
    # Concurrent/restarted attempts elect one immutable result. Loser files are not published.
    won = store.publish(commit, canonical(manifest))
    if won:
        published = store.read(commit)
        if published != canonical(manifest):
            raise OSError("Published weekly commit readback mismatch")
        return {**manifest, "output_manifest": commit, "status": "committed"}
    result = committed_result(store, plan)
    if result is None:
        raise OSError("Published weekly commit disappeared")
    return {**result, "status": "committed" if won else "reused"}
