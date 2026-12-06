"""Analysis portion of the public test-status contract.

The API overlays newer CREATED/RUNNING/PAUSED sessions from its own database.
This projection distinguishes invalid test attempts from infrastructure errors.
"""
from copy import deepcopy
from running_model.schemas import RunKind

TESTS = (("r1", RunKind.TEST_EASY20), ("r2", RunKind.TEST_6MIN), ("r3", RunKind.TEST_12MIN))


def public_state(current, user_id, initialization):
    if current is None:
        return None
    row = deepcopy(current)
    state = row["state_json"]
    state["user_id"] = str(user_id)
    state["initialization_status"] = initialization
    # Preserve the old model key for existing readers and add the OpenAPI name.
    for zone in state["zones"]:
        zone["pace_sec_per_km"] = zone["pace_sec_km"]
    return row


def test_status(parsed, results, selected_tests, current, initialization, *, invalid_test_reasons=None):
    by_id = {result["run_id"]: result for result in results}
    selected = {run.kind: run.run_id for run in selected_tests}
    latest = {run.kind: run.run_id for run, _, _ in parsed if run.kind in {kind for _, kind in TESTS}}
    steps, reasons = {}, {}
    preceding_complete = True
    next_kind = None
    for key, kind in TESTS:
        rid = selected.get(kind) or latest.get(kind)
        result = by_id.get(rid)
        if result:
            status = {"COMPLETED": "COMPLETED", "WAITING": "PROCESSING", "INVALID": "INVALID"}[result["status"]]
            if result["reason"]:
                reasons[key] = result["reason"]
        else:
            status = "AVAILABLE" if preceding_complete and current is None else "LOCKED"
        steps[key] = dict(status=status, run_id=rid)
        if current is None and next_kind is None and status in ("AVAILABLE", "INVALID") and preceding_complete:
            next_kind = kind.value.upper()
        preceding_complete = preceding_complete and status == "COMPLETED"
    return dict(initialization_status=initialization if current is not None else ("IN_PROGRESS" if latest else "NOT_STARTED"),
                tests=steps, next_run_type=next_kind,
                retest_due_at=None if current is None else current["state_json"]["next_test_due_at"],
                analysis_reasons=reasons,
                # Key by run_id so retried attempts and RETEST_12MIN remain distinguishable.
                invalid_test_reasons=dict(invalid_test_reasons or {}))
