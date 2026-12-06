"""Sanitized fixture shared by the Python service and Java interop tests."""

import dataclasses
import json
from pathlib import Path

from paceon_contracts.raw_run import build_run_raw
from running_model.fixtures import runner_a_state
from running_model.records import json_ready


RUN_ID = "11111111-1111-4111-8111-111111111111"
ROOT = Path(__file__).resolve().parents[2]


def request_fixture():
    batch = json.loads((ROOT / "pipeline-tests/samples/run-metrics-batch-v2-sanitized.json").read_text())
    event = build_run_raw(run_id=RUN_ID, run_session_id=42, user_id=7, batch=batch,
                          received_at="2026-09-15T00:00:04Z")
    state = runner_a_state().replace(user_id="7")
    return {
        "protocol_version": 2, "input_kind": "RUN_RAW_V2", "run_id": RUN_ID,
        "user_id": 7, "run_session_id": 42, "input_revision": 1,
        "processed_at": "2026-09-15T00:10:00Z",
        "ended": {"event_id": "44444444-4444-4444-8444-444444444444", "event_version": 2,
                  "run_id": RUN_ID, "user_id": 7, "ended_at": "2026-09-15T00:00:03Z",
                  "last_sequence": 4, "total_sample_count": 4, "reason": "phone_ended"},
        "batches": [event],
        "context": {"run_kind": "daily", "tz_offset_min": 540, "rpe_cr10": None,
                    "prescription_id": None, "effort_start_s": 0,
                    "device": {"model": None, "hr_sensor": None, "distance_source": "gps"},
                    "phone_events": [], "runner_state": json_ready(dataclasses.asdict(state)),
                    "prescription": None},
    }
