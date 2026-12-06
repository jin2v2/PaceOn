"""Serialize a full model output for the service-owned persistence boundary."""

from __future__ import annotations

from typing import Any

from .pipeline import PostRunOutput
from .records import json_ready


def completed_analysis(output: PostRunOutput, *, input_revision: int, input_fingerprint: str) -> dict[str, Any]:
    if type(input_revision) is not int or input_revision < 1:
        raise ValueError("input_revision must be positive")
    if not isinstance(input_fingerprint, str) or len(input_fingerprint) != 64:
        raise ValueError("input_fingerprint must be a SHA-256 hex digest")
    if any(character not in "0123456789abcdef" for character in input_fingerprint):
        raise ValueError("input_fingerprint must be lowercase hexadecimal")
    report = dict(output.report.report_json)
    report["provenance"] = {
        "algo_version": output.algo_version,
        "input_revision": input_revision,
        "input_fingerprint": input_fingerprint,
    }
    heart_rate_status = "COMPLETED" if output.run_record.hr_quality == "ok" else "UNAVAILABLE"
    return {
        "analysis_status": "COMPLETED",
        "capabilities": {
            "distance_pace": "COMPLETED",
            "heart_rate": heart_rate_status,
            "heart_rate_reason": (
                None if heart_rate_status == "COMPLETED" else f"hr_quality_{output.run_record.hr_quality}"
            ),
        },
        "run_id": output.run_id,
        "user_id": output.user_id,
        "algo_version": output.algo_version,
        "input_revision": input_revision,
        "input_fingerprint": input_fingerprint,
        "run_record": json_ready(output.run_record.to_row()),
        "report_json": json_ready(report),
    }
