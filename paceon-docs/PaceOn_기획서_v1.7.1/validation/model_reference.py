"""Integration policy examples, not the missing running_model implementation.

Serialized examples do not establish DB isolation, worker behavior or device quality.
"""
import copy
import hashlib
import json
from datetime import timedelta

def onboarding_path(answers, walking_seconds, active_seconds=1200):
    if answers and (len(answers) != 7 or any(type(x) is not bool for x in answers)):
        raise ValueError('incomplete submitted screening')
    return 'BEGINNER' if any(answers or []) or walking_seconds > 180 or active_seconds < 1185 else 'STANDARD'

def effort_valid(duration, start, required, pauses=()):
    return duration-start >= required-15 and not any(a < start+required and b > start for a,b in pauses)

def hr_quality(samples, active_seconds, covered_seconds):
    if not samples:return 'none'
    valid=sum(40 <= hr <= 220 and abs(jump) <= 15 for hr,jump in samples)
    return 'ok' if valid/len(samples) >= .8 and active_seconds > 0 and covered_seconds/active_seconds >= .8 else 'low'

def compliance_label(score, completion):
    if completion < .6:return '미완료'
    if score >= 85 and completion >= .9:return '계획대로'
    return '대체로' if score >= 70 else '벗어남'

def condition_label(ratio, decoupling=None):
    if ratio is None:return None
    if decoupling is not None and decoupling > 5:return '높음'
    return '낮음' if ratio <= .97 else '평소 수준' if ratio <= 1.02 else '조금 높음' if ratio <= 1.05 else '높음'

def drift_retest_due(passive_estimate, calibration):
    return abs(passive_estimate-calibration) >= 2

def effective_auto_pause(kind, prescription_id=None, setting=False):
    return bool(setting) if kind=='daily' and prescription_id is None else False

def reward_eligible(distance, source='gps', gps_quality='ok', ready=True, deleted=False):
    return ready and not deleted and distance >= 1000 and source != 'manual' and gps_quality != 'low'

def chunk_relations(run_id, chunk):
    messages=chunk['messages']; sequences=[m['sequence'] for m in messages]
    if not messages or len(set(sequences)) != len(sequences):raise ValueError('sequence duplicate')
    if min(sequences) != chunk['seq_from'] or max(sequences) != chunk['seq_to']:raise ValueError('sequence range')
    if any(m['sessionId'] != run_id for m in messages):raise ValueError('session')
    if any(e['run_id'] != run_id for e in chunk.get('phone_events',[])):raise ValueError('phone run')

class Ingest:
    def __init__(self):
        self.chunks={};self.sequences={};self.messages={};self.last_at=None;self.ended=None;self.deleted=False;self.reprocess=[];self.rpe=None;self.revision=0
    def receive(self, run_id, chunk, now):
        if self.deleted:raise ValueError('deleted')
        chunk_relations(run_id,chunk)
        digest=lambda value:hashlib.sha256(json.dumps(value,sort_keys=True,separators=(',',':'),allow_nan=False).encode()).hexdigest()
        key=chunk['chunk_id'];value=digest(chunk)
        if key in self.chunks:
            if self.chunks[key]!=value:raise ValueError('chunk conflict')
            return 'DUPLICATE'
        for m in chunk['messages']:
            old=self.sequences.get(m['sequence'])
            if old is not None and old != digest(m):raise ValueError('sequence conflict')
        self.chunks[key]=value
        was_ended=self.ended is not None
        for m in chunk['messages']:
            self.sequences[m['sequence']]=digest(m);self.messages[m['sequence']]=copy.deepcopy(m)
        self.last_at=now;self.revision+=1
        active=False
        for seq in sorted(self.messages):
            message=self.messages[seq]
            if message['state']=='ACTIVE':active=True
            if message['state']=='ENDING' and active:
                self.ended=message['sentAt'];break
        if was_ended:self.reprocess.append('late_chunk')
        return 'ACCEPTED'
    def timeout(self,now):
        if not self.deleted and self.ended is None and self.last_at is not None and now-self.last_at >= timedelta(minutes=10):
            self.ended=self.messages[max(self.messages)]['sentAt'];return True
        return False
    def submit_rpe(self,value):
        if self.deleted or type(value) not in (int,float) or not 0 <= value <= 10:raise ValueError('rpe')
        if self.rpe is not None:
            if self.rpe != value:raise ValueError('rpe conflict')
            return
        self.rpe=value;self.revision+=1;self.reprocess.append('rpe_arrived')
    def delete(self):
        self.deleted=True;self.chunks.clear();self.sequences.clear();self.messages.clear();self.rpe=None;self.reprocess.clear()

class StateProjection:
    def __init__(self):self.revision=0;self.generation=1;self.current=None;self.deleted=False
    def input_arrived(self):self.revision+=1
    def commit(self,revision,generation,value):
        if self.deleted or revision!=self.revision or generation!=self.generation:return False
        self.current=copy.deepcopy(value);return True
    def activate_version(self):self.generation+=1
    def delete(self):self.deleted=True;self.current=None
