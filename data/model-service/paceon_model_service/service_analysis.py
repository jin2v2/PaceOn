"""Worker-only service adapter. Replays trusted history; never reads or writes a DB.

The public state projection is deliberately separate from the private full state.
Initialization requires all three measured tests; the documented effort offset
default is zero. Historical prescriptions are never regenerated during replay.
"""
from __future__ import annotations

from dataclasses import asdict
from datetime import datetime
import math
import uuid

from paceon_contracts.raw_run import unpack_mobile_batches
from paceon_contracts.run_result import project_run_result
from paceon_contracts.summary import canonical, decode, sha256
from running_model.adapter_run_raw import adapt_run_raw_messages
from running_model.adapter_watch import SessionMeta
from running_model.pipeline import initial_state_output, process_run_full, retest_output
from running_model.quality import (active_position, clean_gps, clean_hr, mean_hr, normalize_samples,
                                   make_chart_series, make_splits)
from running_model.records import json_ready
from running_model.report import chart_series_json
from running_model.schemas import Device, Prescription, Quality, RunKind, TestInvalidError, UserProfile
from running_model.service_projection import completed_analysis
from running_model.state import initial_tests_complete, INITIAL_TEST_KINDS
from running_model.test_model import effort_window, validate_r1
from running_model.versioning import ALGO_VERSION, config_hash
from .context_wire import decode_typed
from .ranking_inputs import ranking_input
from .test_status import public_state, test_status

SERVICE_ENDPOINT = "/internal/v3/service-analysis"
MAX_SERVICE_BYTES = 32_000_000
ADAPTER_VERSION = "worker-service-v7"


def _fields(value, names):
    if not isinstance(value, dict) or set(value) != set(names.split()):
        raise ValueError("Unexpected service protocol fields")


def _number(value, minimum, maximum):
    if type(value) not in (int, float) or not math.isfinite(value) or not minimum <= value <= maximum:
        raise ValueError("Numeric input outside service bounds")
    return value


def observation(run, *, fingerprint, status, reason):
    """A test's measured values can be reported before the initial test set is complete."""
    samples, hr_quality = clean_hr(run.samples)
    hr_quality = run.hr_quality if run.hr_quality is not None else hr_quality
    samples, pauses, gps_quality = clean_gps(samples, run.pauses, distance_source=run.distance_source)
    samples = normalize_samples(samples, pauses)
    distance = samples[-1].dist_m - samples[0].dist_m
    duration = samples[-1].t_active_s or 0
    avg_hr = mean_hr(samples) if hr_quality == Quality.OK else None
    record = dict(distance_m=distance, duration_s=duration, elapsed_s=run.elapsed,
                  avg_pace_sec_km=duration * 1000 / distance if distance > 0 else None, avg_hr=avg_hr)
    report = {
        "run_id": run.run_id, "algo_version": ALGO_VERSION,
        "summary": {key: None if value is None else int(round(value)) for key, value in record.items()},
        "verdict": {"label": None, "score": None, "reason_keys": [reason] if reason else [], "tags": []},
        "segments": [], "splits": [dict(min=s.index + 1, pace=s.pace_sec_km, hr=s.avg_hr, segment_idx=None)
                                     for s in make_splits(samples, pauses)],
        "pauses": [dict(start_active_s=int(round(active_position(p.start_s, pauses))),
                        duration_s=int(round(p.seconds)), type=p.type) for p in pauses],
        "chart_series": chart_series_json(make_chart_series(samples, pauses)),
        # 테스트 회차는 공개 랭킹 대상이 아니다 (ranking-contract §1). 키 모양만 맞춘다.
        "km_splits": [], "best_km_split": None,
        "condition": {"label": None, "hr_cost_ratio": None, "decoupling_pct": None,
                      "excluded_from_vdot": True, "reason_key": "test_observation"},
        "level": None, "next": None,
        "test_status": status, "data_notes": [reason] if reason else [],
        "rpe": {"value": run.rpe_cr10, "asked": run.rpe_cr10 is None},
        "provenance": {"algo_version": ALGO_VERSION, "input_revision": 1, "input_fingerprint": fingerprint},
    }
    if hr_quality != Quality.OK:
        report["data_notes"].append("hr_quality_" + hr_quality.value)
    if gps_quality == Quality.LOW:
        report["data_notes"].append("gps_quality_low")
    return dict(analysis_status="COMPLETED", run_record=record, report_json=report,
                capabilities={"distance_pace": "COMPLETED",
                              "heart_rate": "COMPLETED" if hr_quality == Quality.OK else "UNAVAILABLE"})


def analyze_service_request(body: bytes) -> bytes:
    if not 0 < len(body) <= MAX_SERVICE_BYTES:
        raise ValueError("Service request too large")
    return canonical(analyze_service_input(decode(body), request_sha256=sha256(body)))


def analyze_service_input(request: dict, *, request_sha256=None) -> dict:
    _fields(request, "protocol_version user_id processed_at profile tz_offset_min runs")
    if request["protocol_version"] != 3 or type(request["user_id"]) is not int or request["user_id"] < 1:
        raise ValueError("Invalid service identity/protocol")
    uid = str(request["user_id"])
    processed = datetime.fromisoformat(request["processed_at"].replace("Z", "+00:00"))
    if processed.utcoffset() is None:
        raise ValueError("processed_at requires offset")
    if type(request["tz_offset_min"]) is not int or not -720 <= request["tz_offset_min"] <= 840:
        raise ValueError("Invalid time zone")
    profile = None
    if request["profile"] is not None:
        profile = decode_typed(UserProfile, request["profile"])
        if profile.user_id != uid:
            raise ValueError("Foreign profile")
        _number(profile.age, 1, 120)
        _number(profile.height_cm, 50, 260)
        _number(profile.weight_kg, 10, 400)
    entries = request["runs"]
    if not isinstance(entries, list) or not entries or len(entries) > 250:
        raise ValueError("Expected 1..250 runs")
    parsed, ids, session_ids = [], set(), set()
    for entry in entries:
        _fields(entry, "run_id run_session_id run_kind rpe_cr10 prescription_id prescription effort_start_s last_sequence total_sample_count batches phone_events")
        rid = str(uuid.UUID(entry["run_id"]))
        sid = entry["run_session_id"]
        if rid in ids or type(sid) is not int or sid < 1 or sid in session_ids:
            raise ValueError("Duplicate or invalid run identity")
        ids.add(rid)
        session_ids.add(sid)
        kind = RunKind(entry["run_kind"])
        rpe = entry["rpe_cr10"]
        if rpe is not None:
            _number(rpe, 0, 10)
        offset = entry["effort_start_s"]
        if offset is not None:
            _number(offset, 0, 86400)
        if not isinstance(entry["phone_events"], list):
            raise ValueError("Phone events must be a list")
        messages = unpack_mobile_batches(rid, entry["batches"], last_sequence=entry["last_sequence"],
                                         total_sample_count=entry["total_sample_count"])
        run = adapt_run_raw_messages(rid, messages,
            SessionMeta(user_id=uid, kind=kind, tz_offset_min=request["tz_offset_min"],
                        prescription_id=entry["prescription_id"], rpe_cr10=rpe,
                        device=Device(), effort_start_s=offset or 0), phone_events=entry["phone_events"])
        prescription = None if entry["prescription"] is None else decode_typed(Prescription, entry["prescription"])
        if prescription is not None and (prescription.user_id != uid or prescription.prescription_id != run.prescription_id):
            raise ValueError("Foreign prescription")
        parsed.append((run, entry, prescription))
    parsed.sort(key=lambda item: (item[0].started_at, item[0].run_id))
    # Replaying the source history also repairs downstream state after a late historical RPE.
    state = current = None
    initialization = None
    prior, tests, results, prefix = [], [], [], []
    invalid_test_reasons = {}
    blocked = False
    state_reason = "WAITING_INITIAL_TESTS"
    for run, entry, prescription in parsed:
        prefix.append(entry)
        fingerprint = sha256(canonical({"profile": request["profile"],
                                       "tz_offset_min": request["tz_offset_min"], "runs": prefix,
                                       "adapter_version": ADAPTER_VERSION, "config_hash": config_hash()}))
        reason, status, prepared = None, "COMPLETED", None
        hard_test = run.kind in (RunKind.TEST_6MIN, RunKind.TEST_12MIN, RunKind.RETEST_12MIN)
        if blocked:
            status, reason = "WAITING", "WAITING_PRIOR_RUN"
        else:
            try:
                if hard_test:
                    effort_window(run, 6 if run.kind == RunKind.TEST_6MIN else 12)
                elif run.kind == RunKind.TEST_EASY20:
                    validate_r1(run)
                if state is None and run.kind in INITIAL_TEST_KINDS:
                    tests = [item for item in tests if item.kind != run.kind]
                    tests.append(run)
                    state_reason = "WAITING_PROFILE" if profile is None else "WAITING_INITIAL_TESTS"
                    if profile is not None and initial_tests_complete(tests):
                        initialized = initial_state_output(profile, tests)
                        state, current, state_reason = initialized.state, initialized.current, None
                        initialization = "READY"
                    prepared = observation(run, fingerprint=fingerprint,
                                           status="INITIALIZED" if state else "RECORDED", reason=state_reason)
                elif state is None:
                    status, reason = "WAITING", state_reason
                elif run.kind in (RunKind.RETEST_12MIN, RunKind.TEST_12MIN):
                    out = retest_output(state, run, prior)
                    state, current = out.state, out.current
                    initialization = "READY"
                    prepared = observation(run, fingerprint=fingerprint, status="RETESTED", reason=None)
                    prepared["report_json"]["level"] = {"vdot_after": state.vdot, "method": "retest"}
                elif run.kind != RunKind.DAILY:
                    # Repeated R1/R2 after initialization are observations, not daily
                    # training deltas, and must not initialize the state twice.
                    prepared = observation(run, fingerprint=fingerprint, status="RECORDED", reason="EXTRA_INITIAL_TEST")
                elif prescription is None:
                    status, reason = "WAITING", "WAITING_PRESCRIPTION"
                else:
                    out = process_run_full(state, run, prescription, prior_runs=prior, processed_at=processed)
                    state, current = out.state_after, out.current
                    prepared = completed_analysis(out, input_revision=1, input_fingerprint=fingerprint)
            except TestInvalidError as exc:
                status, reason = "INVALID", "INVALID_TEST_REQUIRES_RETRY"
                invalid_test_reasons[run.run_id] = exc.reason_code
                tests = [item for item in tests if item.run_id != run.run_id]
        if status != "COMPLETED":
            # A failed test attempt must not permanently prevent a later valid retry.
            blocked = status == "WAITING" and not (state is None and run.kind in INITIAL_TEST_KINDS)
            state_reason = reason
        else:
            prior.append(run)
        row = None
        if prepared is not None:
            prepared["report_json"]["ranking"] = ranking_input(run, fingerprint=fingerprint)
            # Prompt author owns prose; numeric analysis never pretends that an LLM comment exists.
            prepared["report_json"]["ai_comment"] = None
            prepared["report_json"]["ai_comment_status"] = "NOT_CONFIGURED"
            row = project_run_result(run_session_id=entry["run_session_id"], model_output=prepared,
                                     processed_at=request["processed_at"])
        results.append(dict(run_id=run.run_id, run_session_id=entry["run_session_id"],
                            status=status, reason=reason, result_row=row))
    published = public_state(None if current is None else json_ready(current.to_row()), request["user_id"], initialization)
    test_projection = test_status(parsed, results, tests, published, initialization,
                                  invalid_test_reasons=invalid_test_reasons)
    return dict(protocol_version=3, user_id=request["user_id"],
                request_sha256=request_sha256 or sha256(canonical(request)),
                adapter_version=ADAPTER_VERSION, algo_version=ALGO_VERSION, config_hash=config_hash(),
                state_status="READY" if state is not None and not blocked else (state_reason or "WAITING"),
                # Publish only the successfully replayed prefix. A missing later prescription
                # must not erase the state needed to create that prescription.
                current=published, test_status=test_projection,
                full_state=None if state is None else json_ready(asdict(state)), results=results)
