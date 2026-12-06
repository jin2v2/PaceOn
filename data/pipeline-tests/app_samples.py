"""App-backed primary result plus synthetic boundary cases.

The completed result (3,020m, 147.8bpm, 2.65m/s, 378,000ms/km,
1,122s) mirrors the app's watch/mobile result fixture. Backend bindings,
event metadata, correction predecessor, and missing-value cases remain
synthetic because an API response is not available yet.
"""
from copy import deepcopy
from uuid import UUID

from paceon_contracts.app_result import build_event


def record(index=201, revision=1, *, dated=True, averages=True):
    return {
        "upload": {
            "sessionId": f"1789254000000-{index}", "sequence": 42 + revision,
            "measuredAtEpochMs": 1789255800000,
            "distanceMeters": 3020.0, "averageHeartRateBpm": 147.8 if averages else None,
            "averageSpeedMetersPerSecond": 2.65 if averages else None,
            "averagePaceMillisPerKilometer": 378000.0 if averages else None,
            "activeDurationSeconds": 1122, "isFinal": True,
        },
        "binding": {
            "id": index, "session_uuid": str(UUID(int=index)), "user_id": 7,
            "client_session_id": f"1789254000000-{index}", "run_type": "TARGET",
            "status": "ENDED", "started_at": "2026-09-13T08:00:00+09:00" if dated else None,
            "ended_at": "2026-09-13T08:31:00+09:00" if dated else None,
        },
        "event_id": str(UUID(int=index * 100 + revision)), "revision": revision,
        "emitted_at": "2026-09-13T08:32:00+09:00",
    }


def records():
    first = record()
    first["upload"]["distanceMeters"] = 3000.0
    correction = record(revision=2)
    other = record(202, averages=False)
    other["upload"]["distanceMeters"] = 1000.25
    other["upload"]["activeDurationSeconds"] = 400
    undated = record(203, dated=False, averages=False)
    undated["upload"]["distanceMeters"] = 2000.0
    undated["upload"]["activeDurationSeconds"] = 800
    return [correction, first, other, undated, deepcopy(correction)]


def events():
    return [build_event(**item) for item in records()]


EXPECTED = [
    {"user_id": 7, "week_start": None, "run_type": "TARGET", "final_observations": 1,
     "distance_m": 2000.0, "active_duration_s": 800},
    {"user_id": 7, "week_start": "2026-09-07", "run_type": "TARGET", "final_observations": 2,
     "distance_m": 4020.25, "active_duration_s": 1522},
]
