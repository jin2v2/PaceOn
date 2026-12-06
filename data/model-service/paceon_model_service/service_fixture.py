"""Synthetic mobile-format service fixtures; never import from production code."""
from dataclasses import asdict, replace
from datetime import timedelta, timezone
from uuid import UUID

from running_model.fixtures import RUNNER_A_PROFILE, runner_a_tests, make_run
from running_model.pipeline import initial_state_output
from running_model.records import json_ready
from running_model.schemas import RunKind
from running_model.session_builder import build_session


def entry(run, session_id, prescription=None):
    rid = str(UUID(int=session_id, version=4))
    samples = []
    start = run.started_at.replace(tzinfo=timezone(timedelta(hours=9)))
    for seq, sample in enumerate(run.samples, 1):
        at = (start + timedelta(seconds=sample.t_s)).isoformat()
        speed = (sample.dist_m - run.samples[seq - 2].dist_m) if seq > 1 else 0
        samples.append(dict(seq=seq, capturedAt=at, state="ENDING" if seq == len(run.samples) else "ACTIVE",
            heartRate=None if sample.hr is None else dict(value=sample.hr, sampledAt=at, measurementStatus="VALID", provider="HEALTH_SERVICES", providerStatus=None),
            pace=None, speed=dict(metersPerSecond=speed, sampledAt=at),
            distance=dict(meters=sample.dist_m, calculatedAt=at), location=None))
    batches = []
    for begin in range(0, len(samples), 60):
        subset = samples[begin:begin + 60]
        batches.append(dict(type="RUN_METRICS_BATCH", schemaVersion=2,
            batchId=str(UUID(int=session_id * 10000 + begin, version=4)), clientRunId=rid,
            sequenceStart=subset[0]["seq"], sequenceEnd=subset[-1]["seq"], sampleCount=len(subset), samples=subset))
    return dict(run_id=rid, run_session_id=session_id, run_kind=run.kind.value, rpe_cr10=run.rpe_cr10,
        prescription_id=run.prescription_id, prescription=prescription, effort_start_s=run.effort_start_s,
        last_sequence=len(samples), total_sample_count=len(samples), batches=batches, phone_events=[])


def request_fixture(*, daily=False):
    tests = [replace(r, user_id="7") for r in runner_a_tests()]
    profile = replace(RUNNER_A_PROFILE, user_id="7")
    entries = [entry(run, 101 + index) for index, run in enumerate(tests)]
    if daily:
        state = initial_state_output(profile, tests).state
        created = tests[-1].started_at + timedelta(days=1)
        prescription = build_session(25, "Z2", state, prescription_id="501", created_at=created)
        run = make_run("daily", RunKind.DAILY, created + timedelta(minutes=1), [(1500, 2.4, 140)],
                       rpe=4, prescription_id="501", user_id="7")
        entries.append(entry(run, 104, json_ready(asdict(prescription))))
    return dict(protocol_version=3, user_id=7, processed_at="2026-09-20T01:00:00Z",
                profile=json_ready(asdict(profile)), tz_offset_min=540, runs=entries)


if __name__ == "__main__":
    import sys
    from pathlib import Path
    from paceon_contracts.summary import canonical
    request = request_fixture(daily=True)
    Path(sys.argv[1]).write_bytes(canonical(request))
    if len(sys.argv) > 2:
        from paceon_contracts.raw_run import build_run_raw
        from paceon_hadoop.raw_lake import RawRunLake
        from paceon_hadoop.storage import LocalStore
        lake = RawRunLake(LocalStore(Path(sys.argv[2])))
        for run in request["runs"]:
            for batch in run["batches"]:
                lake.ingest(build_run_raw(run_id=run["run_id"], run_session_id=run["run_session_id"],
                    user_id=7, batch=batch, received_at=request["processed_at"]))
