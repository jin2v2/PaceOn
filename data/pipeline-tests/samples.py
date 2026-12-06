"""Synthetic ERD summaries, deterministic IDs/times for safe replay."""

from copy import deepcopy
import json
from pathlib import Path
from uuid import UUID


def event(run=101, user=7, revision=1, distance=5000, moving=1800, total=1900,
          start="2026-09-07T10:00:00+09:00", end="2026-09-07T10:31:40+09:00",
          kind="TARGET", valid=True, hr=True):
    return {
        "schema_version": 1, "event_id": str(UUID(int=run * 100 + revision)),
        "revision": revision, "emitted_at": "2026-09-15T10:00:00+09:00",
        "session": {"id": run, "session_uuid": str(UUID(int=run)), "user_id": user,
                    "run_type": kind, "status": "COMPLETED", "started_at": start, "ended_at": end},
        "summary": {"is_valid": valid, "distance_m": distance, "moving_time_s": moving,
                    "total_time_s": total, "avg_pace_sec_per_km": None, "verdict": None,
                    "confirmed_at": "2026-09-15T09:59:00+09:00"},
        "heart_rate_summary": {"avg_bpm": 145, "max_bpm": 170,
                               "first_half_avg_bpm": 140, "second_half_avg_bpm": None} if hr else None,
        "splits": [],
    }


def fixtures():
    a = event()
    a["splits"] = [{"split_no": i, "split_distance_m": 1000, "duration_s": 360,
                    "pace_sec_per_km": 360} for i in range(1, 6)]
    newer_a = event(revision=2, distance=6000, moving=2100, total=2200)
    b = event(102, distance=3000, moving=1200, total=1300, hr=False,
              start="2026-09-13T14:30:00Z", end="2026-09-13T14:51:40Z")
    c = event(103, distance=2000, moving=800, total=850,
              start="2026-09-13T15:00:00Z", end="2026-09-13T15:14:10Z")
    d = event(104, user=8, distance=1000, moving=400, total=450, valid=False)
    e = event(105, distance=1000, moving=360, total=360, kind="TEST")
    old_f = event(106, user=8, distance=1500, moving=500, total=550)
    new_f = event(106, user=8, revision=2, distance=1600, moving=600, total=650,
                  start="2026-09-14T10:00:00+09:00", end="2026-09-14T10:10:50+09:00")
    # Newer revision before older revision, plus exact duplicates after correction.
    return [a, b, newer_a, c, d, e, new_f, old_f, deepcopy(newer_a), deepcopy(a)]


EXPECTED = [
    {"user_id": 7, "week_start": "2026-09-07", "run_type": "TARGET", "sessions": 2,
     "valid_sessions": 2, "distance_m": 9000, "moving_time_s": 3300, "total_time_s": 3500},
    {"user_id": 7, "week_start": "2026-09-07", "run_type": "TEST", "sessions": 1,
     "valid_sessions": 1, "distance_m": 1000, "moving_time_s": 360, "total_time_s": 360},
    {"user_id": 7, "week_start": "2026-09-14", "run_type": "TARGET", "sessions": 1,
     "valid_sessions": 1, "distance_m": 2000, "moving_time_s": 800, "total_time_s": 850},
    {"user_id": 8, "week_start": "2026-09-07", "run_type": "TARGET", "sessions": 1,
     "valid_sessions": 0, "distance_m": 1000, "moving_time_s": 400, "total_time_s": 450},
    {"user_id": 8, "week_start": "2026-09-14", "run_type": "TARGET", "sessions": 1,
     "valid_sessions": 1, "distance_m": 1600, "moving_time_s": 600, "total_time_s": 650},
]


if __name__ == "__main__":
    output = Path(__file__).parent / "samples"
    output.mkdir(exist_ok=True)
    (output / "run-summary-v1.json").write_text(json.dumps(fixtures(), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    (output / "expected-weekly.json").write_text(json.dumps(EXPECTED, indent=2) + "\n", encoding="utf-8")
