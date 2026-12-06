"""Create a prescription from an explicit state and user choice; no DB/API mutation.

python -m paceon_model_service.build_prescription --state state.json --user-id 7 --id 123 --zone Z2 --minutes 30 --created-at 2026-09-20T10:00:00+09:00
The service owner must assign the numeric ID and persist/serve the accepted plan.
"""
import argparse
from dataclasses import asdict
from datetime import datetime
from pathlib import Path

from paceon_contracts.summary import canonical, decode
from running_model.records import json_ready
from running_model.schemas import RunnerState
from running_model.session_builder import build_session
from .context_wire import decode_typed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--state", type=Path, required=True)
    parser.add_argument("--user-id", type=int, required=True)
    parser.add_argument("--id", type=int, required=True)
    parser.add_argument("--zone", choices=["Z1", "Z2", "Z3", "Z4", "Z5"], required=True)
    parser.add_argument("--minutes", type=int, required=True)
    parser.add_argument("--created-at", required=True)
    args = parser.parse_args()
    created = datetime.fromisoformat(args.created_at.replace("Z", "+00:00"))
    if args.id < 1 or args.user_id < 1 or not 1 <= args.minutes <= 240 or created.utcoffset() is None:
        parser.error("positive user/prescription IDs, 1..240 minutes and timestamp with offset required")
    state = decode_typed(RunnerState, decode(args.state.read_bytes()))
    if state.user_id != str(args.user_id):
        parser.error("state user does not match --user-id")
    prescription = build_session(args.minutes, args.zone, state,
                                 prescription_id=str(args.id), created_at=created)
    print(canonical(json_ready(asdict(prescription))).decode())


if __name__ == "__main__":
    main()
