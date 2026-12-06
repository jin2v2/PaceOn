"""Shared raw analysis entry point for Python workers and the legacy HTTP adapter."""

from __future__ import annotations

from datetime import datetime

from paceon_contracts.raw_run import backend_batch, unpack_mobile_batches, validate_run_ended, validate_run_raw
from paceon_contracts.run_result import project_run_result
from paceon_contracts.summary import canonical, decode, sha256
from running_model.adapter_run_raw import adapt_run_raw_messages
from running_model.adapter_watch import SessionMeta
from running_model.pipeline import process_run_full
from running_model.schemas import Device, Prescription, RunKind, RunnerState
from running_model.service_projection import completed_analysis
from running_model.records import json_ready
from running_model.versioning import config_hash

from .context_wire import decode_typed


RAW_ENDPOINT = "/internal/v2/raw-analysis"
MAX_RAW_REQUEST_BYTES = 8_000_000


def analyze_raw_request(body: bytes) -> bytes:
    if not 0 < len(body) <= MAX_RAW_REQUEST_BYTES:
        raise ValueError("Invalid raw request size")
    request = decode(body)
    return canonical(analyze_raw_input(request, request_sha256=sha256(body)))


def analyze_raw_input(request: dict, *, request_sha256: str | None = None,
                      prior_runs=None, include_model_rows: bool = False) -> dict:
    """No HTTP or DB I/O. Workers pass a pinned input and explicit prior history."""
    request_sha256 = request_sha256 or sha256(canonical(request))
    required = {"protocol_version", "input_kind", "run_id", "user_id", "run_session_id",
                "input_revision", "processed_at", "ended", "batches", "context"}
    if not isinstance(request, dict) or set(request) != required:
        raise ValueError("Invalid raw request fields")
    if request["protocol_version"] != 2 or request["input_kind"] not in {
        "RUN_RAW_V2", "RUN_METRICS_BATCH_V2"
    }:
        raise ValueError("Unsupported raw analysis protocol")
    if type(request["user_id"]) is not int or request["user_id"] < 1:
        raise ValueError("Invalid user_id")
    if type(request["run_session_id"]) is not int or request["run_session_id"] < 1:
        raise ValueError("Invalid run_session_id")
    if type(request["input_revision"]) is not int or request["input_revision"] < 1:
        raise ValueError("Invalid input_revision")
    if not isinstance(request["batches"], list):
        raise ValueError("batches must be a list")
    ended = validate_run_ended(request["ended"])
    if ended["run_id"] != request["run_id"] or ended["user_id"] != request["user_id"]:
        raise ValueError("End marker identity differs")
    if request["input_kind"] == "RUN_RAW_V2":
        events = [validate_run_raw(batch) for batch in request["batches"]]
        if any(event["run_id"] != request["run_id"] or event["user_id"] != request["user_id"]
               or event["run_session_id"] != request["run_session_id"] for event in events):
            raise ValueError("Raw batch identity differs")
        events.sort(key=lambda event: (
            event["sequence_start"], event["sequence_end"], event["batch_id"]
        ))
        batches = [backend_batch(event) for event in events]
        model_messages = unpack_mobile_batches(
            request["run_id"], batches,
            last_sequence=ended["last_sequence"],
            total_sample_count=ended["total_sample_count"],
        )
    else:
        batches = sorted(request["batches"], key=lambda batch: (
            batch.get("sequenceStart", -1), batch.get("sequenceEnd", -1), batch.get("batchId", "")
        ))
        model_messages = unpack_mobile_batches(
            request["run_id"], batches,
            last_sequence=ended["last_sequence"],
            total_sample_count=ended["total_sample_count"],
        )
    context = request["context"]
    if context is None:
        return {"protocol_version": 2, "input_kind": request["input_kind"],
                          "request_sha256": request_sha256, "run_id": request["run_id"],
                          "user_id": request["user_id"], "run_session_id": request["run_session_id"],
                          "input_revision": request["input_revision"], "analysis_status": "WAITING_CONTEXT",
                          "reasons": ["trusted_runner_state_missing"], "result_row": None}
    context_fields = {"run_kind", "tz_offset_min", "rpe_cr10", "prescription_id", "effort_start_s",
                      "device", "phone_events", "runner_state", "prescription"}
    if not isinstance(context, dict) or set(context) != context_fields:
        raise ValueError("Invalid trusted model context fields")
    state = decode_typed(RunnerState, context["runner_state"])
    if state.user_id != str(request["user_id"]):
        raise ValueError("Runner state belongs to another user")
    prescription = None if context["prescription"] is None else decode_typed(Prescription, context["prescription"])
    if prescription is not None and (prescription.user_id != state.user_id
                                     or prescription.prescription_id != context["prescription_id"]):
        raise ValueError("Prescription binding differs")
    if not isinstance(context["phone_events"], list):
        raise ValueError("phone_events must be an array")
    if type(context["tz_offset_min"]) is not int:
        raise ValueError("tz_offset_min must be integer")
    if context["rpe_cr10"] is not None and (type(context["rpe_cr10"]) not in (int, float)
                                              or not 0 <= context["rpe_cr10"] <= 10):
        raise ValueError("rpe_cr10 must be in 0..10 or null")
    if type(context["effort_start_s"]) not in (int, float) or context["effort_start_s"] < 0:
        raise ValueError("effort_start_s must be non-negative")
    meta = SessionMeta(user_id=state.user_id, kind=RunKind(context["run_kind"]),
                       tz_offset_min=context["tz_offset_min"],
                       prescription_id=context["prescription_id"], rpe_cr10=context["rpe_cr10"],
                       device=decode_typed(Device, context["device"]),
                       effort_start_s=context["effort_start_s"])
    run = adapt_run_raw_messages(
        request["run_id"], model_messages, meta, phone_events=context["phone_events"]
    )
    fingerprint_input = {"ended": ended, "batches": batches, "context": context}
    if prior_runs is not None:
        from dataclasses import asdict
        if any(item.user_id != state.user_id or item.run_id == run.run_id for item in prior_runs):
            raise ValueError("Prior history identity differs")
        fingerprint_input["prior_runs"] = [json_ready(asdict(item)) for item in prior_runs]
    fingerprint = sha256(canonical(fingerprint_input))
    processed_at = datetime.fromisoformat(request["processed_at"].replace("Z", "+00:00"))
    if processed_at.tzinfo is None:
        raise ValueError("processed_at must have UTC offset")
    output = process_run_full(state, run, prescription, prior_runs=prior_runs or (), processed_at=processed_at)
    prepared = completed_analysis(output, input_revision=request["input_revision"],
                                  input_fingerprint=fingerprint)
    result_row = project_run_result(run_session_id=request["run_session_id"],
                                    model_output=prepared, processed_at=request["processed_at"])
    response = {"protocol_version": 2, "input_kind": request["input_kind"], "request_sha256": request_sha256,
                      "run_id": request["run_id"], "user_id": request["user_id"],
                      "run_session_id": request["run_session_id"], "input_revision": request["input_revision"],
                      "input_fingerprint": fingerprint, "analysis_status": "COMPLETED",
                      "capabilities": prepared["capabilities"], "result_row": result_row}
    if include_model_rows:
        response.update(algo_version=output.algo_version, config_hash=config_hash(), model_rows={
            "run_record": json_ready(output.run_record.to_row()),
            "segments_actual": [json_ready(row.to_row()) for row in output.segments_actual],
            "compliance": None if output.compliance is None else json_ready(output.compliance.to_row()),
            "condition": json_ready(output.condition.to_row()),
            "metrics": json_ready(output.metrics.to_row()),
            "snapshots": [json_ready(row.to_row()) for row in output.snapshots],
            "current": json_ready(output.current.to_row()),
            "report": json_ready(output.report.to_row()),
        })
    return response
