"""Validate local mobile capture directories without copying sensitive raw data."""

from __future__ import annotations

import argparse
import json
from pathlib import Path

from paceon_contracts.raw_run import (
    mobile_batch_to_run_raw_chunk,
    validate_mobile_batch,
    validate_mobile_stream_end,
)
from paceon_contracts.summary import canonical


def inspect(root: Path) -> dict:
    batches = []
    ended = []
    for path in sorted(root.rglob("*.json")):
        try:
            value = json.loads(path.read_text(encoding="utf-8"))
        except (UnicodeError, json.JSONDecodeError) as exc:
            raise ValueError(f"Invalid JSON: {path}") from exc
        if value.get("type") == "RUN_METRICS_BATCH":
            validate_mobile_batch(value)
            batches.append((path, value, mobile_batch_to_run_raw_chunk(value)))
        elif value.get("type") == "RUN_METRICS_STREAM_ENDED":
            validate_mobile_stream_end(value)
            ended.append((path, value))

    by_run: dict[str, dict] = {}
    for path, source, upload in batches:
        run = by_run.setdefault(source["clientRunId"], {"sequences": {}, "chunks": 0, "samples": 0, "duplicates": 0})
        for message in upload["messages"]:
            sequence = message["sequence"]
            encoded = canonical(message)
            if sequence in run["sequences"]:
                if run["sequences"][sequence] != encoded:
                    raise ValueError(f"Conflicting sequence in {path}: {sequence}")
                run["duplicates"] += 1
            else:
                run["sequences"][sequence] = encoded
        run["chunks"] += 1
        run["samples"] += len(upload["messages"])

    completed = 0
    for path, event in ended:
        run_id = event.get("clientRunId")
        if run_id not in by_run:
            raise ValueError(f"End marker has no batches: {path}")
        sequence_values = set(by_run[run_id]["sequences"])
        total, last = event.get("totalSampleCount"), event.get("lastSequence")
        if (type(total) is not int or type(last) is not int
                or len(sequence_values) != total or max(sequence_values) != last):
            raise ValueError(f"End marker does not match batches: {path}")
        first = last - total + 1
        if sequence_values != set(range(first, last + 1)):
            raise ValueError(f"Run has sequence gaps: {path}")
        completed += 1
    return {
        "root": str(root.resolve()),
        "runs": len(by_run),
        "chunks": len(batches),
        "samples": sum(run["samples"] for run in by_run.values()),
        "duplicate_samples": sum(run["duplicates"] for run in by_run.values()),
        "ended_runs": completed,
    }


def main():
    parser = argparse.ArgumentParser(description="Validate RUN_METRICS_BATCH v2 folders")
    parser.add_argument("roots", nargs="+", type=Path)
    args = parser.parse_args()
    print(json.dumps([inspect(root) for root in args.roots], ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
