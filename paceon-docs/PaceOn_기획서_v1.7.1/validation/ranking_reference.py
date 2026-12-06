"""Retained ranking invariants, independent of model ability tier."""
from datetime import datetime, timedelta, timezone

def instant(value):
    return datetime.fromisoformat(value.replace("Z", "+00:00")).astimezone(timezone.utc)

def week_of(ended_at):
    local = instant(ended_at).astimezone(timezone(timedelta(hours=9)))
    year, week, _ = local.isocalendar()
    return f"{year:04}-W{week:02}"

def tier_for_distance(distance):
    if type(distance) is not int or distance < 0:
        raise ValueError("distance")
    return min(5, distance // 10000 + 1)

def next_tier(current, distance, first_week=False):
    if type(current) is not int or not 1 <= current <= 5:
        raise ValueError("tier")
    raw = tier_for_distance(distance)
    return 1 if first_week else max(raw, current - 1)

def inactive_tiers(current, weeks):
    for _ in range(weeks):
        current = next_tier(current, 0)
    return current

class TierAssignmentBook:
    """Frozen input boundary model; caller supplies a durably sealed source."""
    def __init__(self):
        self.assignments = {}

    def assign(self, user, week, current, distance, first_week=False):
        key = (user, week)
        if key not in self.assignments:
            self.assignments[key] = (next_tier(current, distance, first_week), distance)
        return self.assignments[key]

def aggregate_ranking(runs, week, cutoff=None):
    selected = [r for r in runs if r["valid"] and not r["is_test"]
                and not r.get("deleted", False) and week_of(r["ended_at"]) == week
                and (cutoff is None or instant(r["applied_at"]) < instant(cutoff))]
    total = sum(r["distance"] for r in selected)
    reached = max((r["ended_at"] for r in selected), key=instant, default=None)
    candidates = [(s["pace"], s["ended_at"], r["id"], s["index"])
                  for r in selected for s in r["splits"]
                  if s["type"] == "FULL" and s["distance"] == 1000
                  and s["pace"] is not None and s["pace"] > 0]
    best = min(candidates, key=lambda x: (x[0], instant(x[1]), x[2], x[3]), default=None)
    return dict(totalDistanceM=total, reachedAt=reached, runCount=len(selected),
                bestPaceSecPerKm=best[0] if best else None,
                bestPaceReachedAt=best[1] if best else None,
                bestPaceRunId=best[2] if best else None,
                bestPaceSplitIndex=best[3] if best else None)

def rank_entries(projections, tier, metric):
    if metric not in {"DISTANCE", "PACE"}:
        raise ValueError("metric")
    score = "totalDistanceM" if metric == "DISTANCE" else "bestPaceSecPerKm"
    at = "reachedAt" if metric == "DISTANCE" else "bestPaceReachedAt"
    rows = [dict(p) for p in projections if p["tier"] == tier and
            ((p[score] or 0) > 0) and not p.get("deleted", False)]
    rows.sort(key=lambda p: ((-p[score] if metric == "DISTANCE" else p[score]),
                             instant(p[at]), p["userId"]))
    prior, rank = None, 0
    for index, row in enumerate(rows, 1):
        if row[score] != prior:
            rank = index
        row.update(rank=rank, displayOrder=index)
        prior = row[score]
    return rows

def ranking_view(rows, user):
    position = next((i for i, r in enumerate(rows) if r["userId"] == user), None)
    return dict(top=[r for r in rows if r["rank"] <= 100],
                me=rows[position] if position is not None else None,
                neighbors=([r for i,r in enumerate(rows)
                            if i != position and abs(i - position) <= 2]
                           if position is not None else []))

class DualRankingProjection:
    def __init__(self, tier="TIER_1", week="2026-W37"):
        self.tier, self.week, self.generation = tier, week, "g1"
        self.ready, self.active = True, True
        self.revision, self.value = 0, None

    def apply(self, generation, payload):
        if generation != self.generation or not self.ready or not self.active:
            return "RETRY"
        revision = payload["revision"]
        if (type(revision) is not int or not 1 <= revision <= 2**53-1
                or payload["tier"] != self.tier or payload["weekId"] != self.week):
            raise ValueError("scope/revision")
        d, pace = payload["totalDistanceM"], payload["bestPaceSecPerKm"]
        companions = [payload[k] for k in
                      ["bestPaceReachedAt", "bestPaceRunId", "bestPaceSplitIndex"]]
        if (type(d) is not int or d < 0 or
                (d == 0) != (payload["reachedAt"] is None)):
            raise ValueError("distance")
        if pace is None:
            if any(v is not None for v in companions):
                raise ValueError("null pace")
        elif (type(pace) is not int or pace < 1 or d < 1000 or
              any(v is None for v in companions)):
            raise ValueError("pace")
        if revision < self.revision:
            return "STALE"
        if revision == self.revision:
            if payload != self.value:
                raise ValueError("revision conflict")
            return "ALREADY_APPLIED"
        self.revision, self.value = revision, dict(payload)
        return "APPLIED"
