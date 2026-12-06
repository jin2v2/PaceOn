"""Generate Java interoperability fixtures using the real Python v2 lake writer."""

import argparse
import json
from pathlib import Path

from paceon_hadoop.storage import LocalStore
from paceon_hadoop.summary_lake import SummaryLake


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--model-output", type=Path, help="Optional synthetic running-model result for Java boundary tests")
    args = parser.parse_args()
    events = json.loads((Path(__file__).parent / "samples/run-summary-v2.json").read_text(encoding="utf-8"))
    lake = SummaryLake(LocalStore(args.output), contract_version=2)
    for event in events:
        lake.ingest(event)
    if args.model_output:
        from dataclasses import asdict
        from datetime import datetime, timezone
        from paceon_contracts.summary import canonical, sha256
        from running_model.fixtures import make_run, runner_a_state
        from running_model.pipeline import process_run_full
        from running_model.records import json_ready
        from running_model.schemas import RunKind
        from running_model.versioning import config_hash

        run = make_run("fixture-model-run", RunKind.DAILY, datetime(2026, 10, 5, 7),
                       [(300, 2.5, (120, 148)), (900, 2.5, 148)], rpe=3)
        state = runner_a_state()
        processed_at = datetime(2026, 10, 5, 0, 30, tzinfo=timezone.utc)
        output = process_run_full(state, run, None, (), processed_at=processed_at)
        rows = {"run_records": [output.run_record.to_row()],
                "run_segments_actual": [r.to_row() for r in output.segments_actual],
                "run_compliance": [] if output.compliance is None else [output.compliance.to_row()],
                "run_condition": [output.condition.to_row()], "run_metrics": [output.metrics.to_row()],
                "runner_state_snapshots": [r.to_row() for r in output.snapshots],
                "runner_state_current": [output.current.to_row()], "run_reports": [output.report.to_row()]}
        fingerprint = sha256(canonical(json_ready({"run": asdict(run), "state": asdict(state),
                                                  "processed_at": processed_at, "config_hash": config_hash()})))
        candidate = {"run_id": output.run_id, "user_id": output.user_id, "input_revision": 2, "generation": 1,
                     "input_sha256": fingerprint, "algo_version": output.algo_version,
                     "config_hash": config_hash(), "rows": json_ready(rows)}
        args.model_output.write_bytes(canonical(candidate))
    print(json.dumps({"committed_revisions": len(lake.snapshot()[0])}))


if __name__ == "__main__":
    main()
