"""Replay local mobile captures through the backend run.raw -> lake path.

The input folders remain in place. The temporary lake is deleted on exit and
the command prints counts only, never sensor values or coordinates.
"""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import tempfile
from uuid import UUID

from paceon_contracts.raw_run import (
    build_run_ended_from_stream_end,
    build_run_raw,
    validate_mobile_batch,
    validate_mobile_stream_end,
)
from paceon_hadoop.raw_lake import RawRunLake
from paceon_hadoop.storage import LocalStore


def stable_uuid4(seed: str) -> str:
    return str(UUID(bytes=hashlib.sha256(seed.encode("utf-8")).digest()[:16], version=4))


def replay(root: Path) -> dict:
    batches: dict[str, list[dict]] = {}
    endings: dict[str, dict] = {}
    for path in sorted(root.rglob("*.json")):
        value = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(value, dict):
            continue
        if value.get("type") == "RUN_METRICS_BATCH":
            validate_mobile_batch(value)
            batches.setdefault(value["clientRunId"], []).append(value)
        elif value.get("type") == "RUN_METRICS_STREAM_ENDED":
            validate_mobile_stream_end(value)
            endings[value["clientRunId"]] = value

    stored = duplicates = messages = unpacked = 0
    with tempfile.TemporaryDirectory() as lake_root:
        lake = RawRunLake(LocalStore(lake_root))
        for user_id, run_id in enumerate(sorted(batches), start=1):
            for source in batches[run_id]:
                event = build_run_raw(
                    run_id=run_id,
                    run_session_id=user_id,
                    user_id=user_id,
                    batch=source,
                    received_at=source["samples"][-1]["capturedAt"],
                )
                outcome = lake.ingest(event)
                stored += outcome == "stored"
                duplicates += outcome == "duplicate"
                messages += event["sample_count"]
            marker = endings[run_id]
            end_event = build_run_ended_from_stream_end(
                marker=marker,
                user_id=user_id,
                ended_at=batches[run_id][-1]["samples"][-1]["capturedAt"],
                event_id=stable_uuid4("run.ended:" + run_id),
            )
            status = lake.readiness(end_event)
            if not status.ready:
                raise RuntimeError(f"{run_id}: {status.status} {status.missing_ranges}")
            model_messages = lake.assembled_messages(end_event)
            if len(model_messages) != end_event["total_sample_count"]:
                raise RuntimeError(f"{run_id}: batch adapter count mismatch")
            unpacked += len(model_messages)
    return {
        "root": str(root.resolve()),
        "runs_ready": len(batches),
        "batches_stored": stored,
        "batch_replays": duplicates,
        "messages_processed": messages,
        "messages_unpacked": unpacked,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("roots", nargs="+", type=Path)
    args = parser.parse_args()
    print(json.dumps([replay(root) for root in args.roots], ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
