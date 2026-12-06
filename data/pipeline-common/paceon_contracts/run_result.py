"""Boundary from a completed Python analysis to the ERD run_results row."""

from __future__ import annotations

from copy import deepcopy
from datetime import datetime, timezone
from typing import Any, Mapping


class IncompleteAnalysis(ValueError):
    pass


def _integer(value: Any, field: str, nullable: bool = False) -> int | None:
    if value is None and nullable:
        return None
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise ValueError(f"{field} must be numeric")
    rounded = int(round(value))
    if rounded < 0:
        raise ValueError(f"{field} must be non-negative")
    return rounded


def project_run_result(*, run_session_id: int, model_output: Mapping[str, Any], processed_at: str) -> dict[str, Any]:
    """Create a persistence DTO without performing a database write.

    ``analysis_status`` must be COMPLETED.  A caller must retain PARTIAL,
    WAITING_CONTEXT and FAILED as worker states instead of publishing a READY
    ``run_results`` row.
    """
    if type(run_session_id) is not int or run_session_id < 1:
        raise ValueError("run_session_id must be a positive ERD identifier")
    if model_output.get("analysis_status") != "COMPLETED":
        raise IncompleteAnalysis("Only completed model analysis can become run_results")
    record = model_output.get("run_record")
    report = model_output.get("report_json")
    if not isinstance(record, Mapping) or not isinstance(report, Mapping):
        raise ValueError("Completed model output requires run_record and report_json")
    capabilities = model_output.get("capabilities", {})
    if capabilities and not isinstance(capabilities, Mapping):
        raise ValueError("capabilities must be an object")
    if capabilities.get("heart_rate") not in (None, "COMPLETED") and record.get("avg_hr") is not None:
        raise ValueError("Unavailable heart-rate analysis cannot publish avg_hr")
    try:
        instant = datetime.fromisoformat(processed_at.replace("Z", "+00:00"))
    except (TypeError, ValueError) as exc:
        raise ValueError("processed_at must be ISO date-time") from exc
    if instant.tzinfo is None or instant.utcoffset() is None:
        raise ValueError("processed_at must include an offset")
    distance = record.get("distance_m")
    if isinstance(distance, bool) or not isinstance(distance, (int, float)) or distance < 0:
        raise ValueError("distance_m must be non-negative")
    return {
        "run_session_id": run_session_id,
        "distance_m": round(float(distance), 1),
        "elapsed_s": _integer(record.get("elapsed_s"), "elapsed_s"),
        "duration_s": _integer(record.get("duration_s"), "duration_s"),
        "avg_pace_sec_per_km": _integer(
            record.get("avg_pace_sec_km"), "avg_pace_sec_per_km", nullable=True
        ),
        "avg_hr_bpm": _integer(record.get("avg_hr"), "avg_hr_bpm", nullable=True),
        "report_json": deepcopy(dict(report)),
        "processed_at": instant.astimezone(timezone.utc).isoformat().replace("+00:00", "Z"),
    }


def project_run_report_result(row: Mapping[str, Any]) -> dict[str, Any]:
    """Project the persistence DTO to final Swagger ``RunResult`` data.

    The service owns the enclosing status response and database lookup.  This
    pure boundary prevents the ERD column ``report_json`` from leaking as an
    obsolete API field and is safe to verify without a PostgreSQL connection.
    """
    required = {
        "run_session_id", "distance_m", "elapsed_s", "duration_s",
        "avg_pace_sec_per_km", "avg_hr_bpm", "report_json", "processed_at",
    }
    if not isinstance(row, Mapping) or set(row) != required:
        raise ValueError("Invalid run_results persistence projection")
    if type(row["run_session_id"]) is not int or row["run_session_id"] < 1:
        raise ValueError("run_session_id must be positive")
    distance = row["distance_m"]
    if isinstance(distance, bool) or not isinstance(distance, (int, float)) or distance < 0:
        raise ValueError("distance_m must be non-negative")
    report = row["report_json"]
    if not isinstance(report, Mapping):
        raise ValueError("report_json must be an object")
    try:
        instant = datetime.fromisoformat(row["processed_at"].replace("Z", "+00:00"))
    except (AttributeError, TypeError, ValueError) as exc:
        raise ValueError("processed_at must be ISO date-time") from exc
    if instant.tzinfo is None or instant.utcoffset() is None:
        raise ValueError("processed_at must include an offset")
    return {
        "distance_m": float(distance),
        "elapsed_s": _integer(row["elapsed_s"], "elapsed_s"),
        "duration_s": _integer(row["duration_s"], "duration_s"),
        "avg_pace_sec_per_km": _integer(
            row["avg_pace_sec_per_km"], "avg_pace_sec_per_km", nullable=True
        ),
        "avg_hr_bpm": _integer(row["avg_hr_bpm"], "avg_hr_bpm", nullable=True),
        "report": deepcopy(dict(report)),
        "processed_at": instant.astimezone(timezone.utc).isoformat().replace("+00:00", "Z"),
    }
