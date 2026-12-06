"""Per-run inputs for weekly ranking, separate from one-minute report splits.

The backend owns eligibility overrides (deletion/fraud), weekly tier sealing,
aggregation and awards. This module never assigns an athlete's model tier to a
weekly ranking tier and never performs a database mutation.
"""
from datetime import datetime, timedelta, timezone
import math

from running_model.quality import (best_km_split, clean_gps, half_up, km_splits,
                                   normalize_samples, ranking_curve, wall_time_for_moving)
from running_model.schemas import Quality, RunKind

KST = timezone(timedelta(hours=9))


def _utc(value):
    return value.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")


def ranking_input(run, *, fingerprint):
    samples, pauses, quality = clean_gps(run.samples, run.pauses, distance_source=run.distance_source)
    samples = normalize_samples(samples, pauses)
    if not samples:
        raise ValueError("Ranking input requires measured samples")
    if run.session_start_ms is not None:
        started = datetime.fromtimestamp(run.session_start_ms / 1000, timezone.utc)
    else:
        started = run.started_at
        if started.utcoffset() is None:
            started = started.replace(tzinfo=timezone(timedelta(minutes=run.tz_offset_min)))
    ended = (datetime.fromtimestamp(run.session_end_ms / 1000, timezone.utc)
             if run.session_end_ms is not None else started + timedelta(seconds=run.elapsed))
    local_end = ended.astimezone(KST)
    week = local_end.replace(hour=0, minute=0, second=0, microsecond=0) - timedelta(days=local_end.weekday())
    origin = samples[0].dist_m
    distances = [sample.dist_m - origin for sample in samples]
    if any(not math.isfinite(d) or d < 0 for d in distances) or any(b < a for a, b in zip(distances, distances[1:])):
        raise ValueError("Ranking distances must be finite and monotonic after cleaning")
    total = distances[-1]
    reasons = []
    if run.kind != RunKind.DAILY:
        reasons.append("TEST_RUN_EXCLUDED")
    if total < 1000:
        reasons.append("DISTANCE_BELOW_1000M")
    if run.distance_source == "manual":
        reasons.append("MANUAL_DISTANCE")
    if quality != Quality.OK:
        reasons.append("GPS_QUALITY_" + quality.value.upper())
    splits = []
    best = None
    if not reasons:
        # Reuse the running model's fixed-km candidates, including exclusion of
        # distance gained during pauses. The tail contributes total distance only.
        candidates = km_splits(ranking_curve(samples, pauses))
        if any(s.duration_s <= 0 or not math.isfinite(s.duration_s) for s in candidates):
            reasons.append("INVALID_ACTIVE_DURATION")
        else:
            for split in candidates:
                wall = wall_time_for_moving(split.end_active_s, pauses)
                splits.append(dict(split_index=split.index, split_type="FULL", distance_m=split.distance_m,
                                   active_duration_s=round(split.duration_s, 6),
                                   pace_sec_per_km=half_up(split.pace_sec_km),
                                   split_ended_at=_utc(started + timedelta(seconds=wall))))
            candidate = best_km_split(candidates)
            if candidate is not None:
                best = next(s for s in splits if s["split_index"] == candidate.index)
    return dict(schema_version=1, source_fingerprint=fingerprint, run_kind=run.kind.value,
                eligible=not reasons, exclusion_reasons=reasons, distance_m=math.floor(total),
                distance_source=run.distance_source, gps_quality=quality.value,
                ended_at=_utc(ended), week_start=week.isoformat(), week_end=(week + timedelta(days=7)).isoformat(),
                best_1km_pace_s=None if best is None else best["pace_sec_per_km"],
                best_1km_ended_at=None if best is None else best["split_ended_at"], splits=splits)
