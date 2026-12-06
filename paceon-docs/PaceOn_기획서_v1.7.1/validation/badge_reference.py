"""Executable badge policy examples; not a production worker, DB, or concurrency proof."""
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone, date
from pathlib import Path
import copy
import json

CATALOG = json.loads((Path(__file__).resolve().parents[1] / 'contracts/badge-catalog.json').read_text(encoding='utf-8'))['badges']
SEOUL = timezone(timedelta(hours=9))


@dataclass(frozen=True)
class Run:
    run_id: str
    distance: int
    started: str
    ended: str
    valid: bool = True
    test: bool = False
    finalized: bool = True
    prescription_bound: bool = False
    revision: int = 1
    deleted: bool = False


def local(value):
    stamp = datetime.fromisoformat(value)
    if stamp.utcoffset() is None:
        raise ValueError('offset required')
    return stamp.astimezone(SEOUL)


def consecutive(values, step):
    best = current = 0
    previous = None
    for value in sorted(set(values)):
        current = current + 1 if previous is not None and value - previous == step else 1
        best = max(best, current)
        previous = value
    return best


def current_runs(runs):
    latest = {}
    for run in runs:
        old = latest.get(run.run_id)
        if old and old.revision == run.revision and old != run:
            raise ValueError('conflicting run revision')
        if old is None or run.revision > old.revision:
            latest[run.run_id] = run
    return [r for r in latest.values() if r.finalized and r.valid and not r.deleted]


class Progress(dict):
    """Numeric progress plus the independent baseline completion gate."""
    baseline_created = False


def progress(runs, baseline_created=False, weekly_seals=()):
    runs = current_runs(runs)
    ordinary = [r for r in runs if not r.test]
    days = [local(r.ended).date() for r in ordinary]
    weeks = {}
    for day in days:
        monday = day - timedelta(days=day.weekday())
        weeks[monday] = weeks.get(monday, 0) + 1
    values = Progress()
    values.baseline_created = baseline_created
    for badge in CATALOG:
        kind, target, params = badge['criteriaType'], badge['targetValue'], badge['criteriaParams']
        if kind == 'FIRST_RUN': value = bool(runs)
        elif kind == 'STATE_INITIALIZED': value = baseline_created
        elif kind == 'FIRST_PRESCRIBED_RUN': value = any(r.prescription_bound for r in ordinary)
        elif kind == 'CUMULATIVE_DISTANCE': value = sum(r.distance for r in runs)
        elif kind == 'SINGLE_RUN_DISTANCE': value = max((r.distance for r in runs), default=0)
        elif kind == 'STREAK_DAYS': value = consecutive(days, timedelta(days=1))
        elif kind == 'HABIT_WEEKS': value = consecutive([w for w,count in weeks.items() if count >= params['minimumRunsPerWeek']],timedelta(days=7))
        elif kind == 'TIME_WINDOW_COUNT': value = sum(params['startHour'] <= local(r.started).hour < params['endHour'] for r in ordinary)
        elif kind == 'TIER_MILESTONE': value = max((s['newTier'] for s in weekly_seals),default=1)
        elif kind == 'WEEKLY_RANK_POSITION': value = any(s['ranks'][params['metric']] is not None and s['ranks'][params['metric']] <= params['maxRank'] for s in weekly_seals)
        else: raise ValueError(kind)
        values[badge['badgeCode']] = min(target, int(value))
    return values


def qualify(values):
    earned = {b['badgeCode'] for b in CATALOG if values[b['badgeCode']] >= b['targetValue']}
    if not values.baseline_created:
        earned.discard('ONBOARDING_COMPLETE')
    return earned


def collection_relationships(collection):
    """Application-level relations which JSON Schema cannot express across array items."""
    catalog = {b['badgeCode']: b for b in CATALOG}
    rows = collection['badges']
    if len(rows) != len(catalog) or {r['badgeCode'] for r in rows} != catalog.keys():
        raise ValueError('catalog coverage / duplicate code')
    for row in rows:
        definition = catalog[row['badgeCode']]
        p = row['progress']
        if row['category'] != definition['category'] or p['unit'] != definition['unit'] or p['targetValue'] != definition['targetValue']:
            raise ValueError('catalog mismatch')
        if not 0 <= p['currentValue'] <= p['targetValue']:
            raise ValueError('progress range')
        if row['status'] == 'LOCKED' and any(row[k] is not None for k in ['sourceRunId','sourceWeekId','achievedTier']):
            raise ValueError('locked badge has acquisition evidence')


def seal_week(histories, cutoff):
    """Freeze old-tier ranking from latest applied revision strictly before cutoff."""
    latest = {}
    for row in histories:
        if local(row['appliedAt']) >= local(cutoff):
            continue
        old = latest.get(row['userId'])
        if old is None or row['revision'] > old['revision']:
            latest[row['userId']] = copy.deepcopy(row)
        elif row['revision'] == old['revision'] and row != old:
            raise ValueError('conflicting projection revision')
    result = {}
    for user, row in latest.items():
        ranks = {}
        for metric, field in [('DISTANCE','distance'), ('PACE','pace')]:
            score = row[field]
            if score is None or score <= 0:
                ranks[metric] = None
                continue
            peers = [r[field] for r in latest.values() if r['oldTier'] == row['oldTier'] and r[field] is not None and r[field] > 0]
            ranks[metric] = 1 + sum(s > score if metric == 'DISTANCE' else s < score for s in peers)
        result[user] = dict(oldTier=row['oldTier'], newTier=row['newTier'],ranks=ranks)
    return result


class BadgeBook:
    """Serialized transaction reference; DB uniqueness/locks still require integration tests."""
    def __init__(self):
        self.badges = {}
        self.outbox = []
        self.deleted = False

    def evaluate(self, values, source_run=None, source_week=None, fail_before_commit=False):
        if self.deleted:
            return
        if (source_run is None) == (source_week is None):
            raise ValueError('one trigger required')
        added = sorted(qualify(values) - self.badges.keys())
        new_rows = {code:dict(badgeCode=code, badgeRevision=1, status='EARNED',sourceRunId=source_run, sourceWeekId=source_week) for code in added}
        if fail_before_commit:
            raise RuntimeError('transaction rolled back')
        self.badges.update(copy.deepcopy(new_rows))
        self.outbox.extend(copy.deepcopy(list(new_rows.values())))

    def delete_run(self, run_id):
        for row in self.badges.values():
            if row['sourceRunId'] == run_id:
                row['sourceRunId'] = None
        # Unsent events referring to deleted records are canceled; earned state is retained.
        self.outbox = [r for r in self.outbox if r['sourceRunId'] != run_id]

    def revoke(self, code, confirmed=False, entitlement_failed=False):
        row = self.badges.get(code)
        if self.deleted or not confirmed or not entitlement_failed or row is None or row['status'] != 'EARNED':
            return
        row.update(status='REVOKED',badgeRevision=2)
        self.outbox.append(copy.deepcopy(row))

    def delete_account(self):
        self.deleted = True
        self.badges.clear()
        self.outbox.clear()


class BadgeProjection:
    def __init__(self):
        self.rows = {}
        self.deleted = False

    def apply(self, event):
        if self.deleted:
            return
        code = event['badgeCode']
        old = self.rows.get(code)
        if old and old['badgeRevision'] == event['badgeRevision']:
            if old != event:
                raise ValueError('conflicting badge revision')
            return
        if old is None or event['badgeRevision'] > old['badgeRevision']:
            self.rows[code] = copy.deepcopy(event)

    def delete_account(self):
        self.deleted = True
        self.rows.clear()
