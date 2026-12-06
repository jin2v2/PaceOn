"""Real running Kafka consumer + WebHDFS + Spark HDFS read/write verification."""

import json
import os
from pathlib import Path
import time

import pyarrow as pa
import pyarrow.parquet as pq

from paceon_contracts.summary import canonical, decode
from paceon_hadoop.summary_lake import SummaryLake
from paceon_kafka.summary import make_store, produce
from paceon_spark.weekly import run_batch


def main():
    sample_root = Path(__file__).resolve().parents[1] / "samples"
    version = int(os.getenv("SUMMARY_VERSION", "1"))
    if version == 2:
        from paceon_contracts.app_result import build_event
        inputs = decode((sample_root / "app-result-bindings-v1.json").read_bytes())
        events = [build_event(**item) for item in inputs]
        if events != decode((sample_root / "run-summary-v2.json").read_bytes()):
            raise AssertionError("Generated Kafka fixture differs from native upload conversion")
    else:
        events = decode((sample_root / "run-summary-v1.json").read_bytes())
    expected_rows = decode((sample_root / ("expected-app-weekly.json" if version == 2 else "expected-weekly.json")).read_bytes())
    store = make_store()
    lake = SummaryLake(store)
    published = produce(events, os.environ["KAFKA_BOOTSTRAP_SERVERS"], os.getenv("SUMMARY_TOPIC", f"dev.run.summary.v{version}"))
    expected = {(e["session"]["session_uuid"], e["revision"]): e for e in events}
    deadline = time.monotonic() + 90
    while True:
        entries, fingerprint = lake.snapshot()
        actual = {(e["session"]["session_uuid"], e["revision"]): e for e, _ in entries}
        if set(expected).issubset(actual):
            break
        if time.monotonic() >= deadline:
            raise TimeoutError("Running summary consumer did not commit expected revisions")
        time.sleep(.5)
    # Dedicated synthetic namespace: refuse to claim fixed totals on mixed data.
    if actual != expected:
        raise AssertionError("Use a dedicated test lake root; snapshot differs from fixtures")
    first = run_batch(store, contract_version=version)
    second = run_batch(store, contract_version=version)
    if first["input_fingerprint"] != second["input_fingerprint"] or first["input_fingerprint"] != fingerprint:
        raise AssertionError("Replay snapshot fingerprint differs")
    if first["output_manifest"] != second["output_manifest"] or second["status"] != "reused":
        raise AssertionError("Identical snapshot should reuse one verified weekly result")
    results = []
    for batch in (first, second):
        manifest = decode(store.read(batch["output_manifest"]))
        if manifest["input_fingerprint"] != fingerprint:
            raise AssertionError("Output manifest is not committed")
        rows = []
        for name in store.list(batch["output_path"]):
            if name.endswith(".parquet"):
                data = store.read(batch["output_path"] + "/" + name)
                rows.extend(pq.ParquetFile(pa.BufferReader(data)).read().to_pylist())
        normalized = [{**row, "week_start": str(row["week_start"]) if row["week_start"] else None} for row in rows]
        normalized.sort(key=lambda row: (row["user_id"], row["week_start"] or "", row["run_type"]))
        if normalized != expected_rows:
            raise AssertionError(f"Spark persisted output mismatch: {normalized}")
        results.append(normalized)
    report = {"result": "PASS", "contract_version": version, "published_events": published, "committed_revisions": len(entries),
              "unique_sessions": len({key[0] for key in actual}), "spark_output_rows": len(results[0]),
              "batch_requests": 2, "new_outputs": sum(b["status"] == "committed" for b in (first, second)),
              "reused_outputs": sum(b["status"] == "reused" for b in (first, second)), "input_fingerprint": fingerprint,
              "output_manifest": second["output_manifest"], "weekly": results[0],
              "backend_connected": False, "execution": "Spark local[2], single Docker host"}
    print(json.dumps(report, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
