"""Draft split-worker wire contract. Backend input DTOs are accepted without mutation."""
from datetime import datetime
import hashlib
from importlib.resources import files
import json
from uuid import UUID
from jsonschema import Draft202012Validator, FormatChecker
from paceon_contracts.summary import canonical, decode

MAX_RESULT_BYTES = 2_000_000
RESULT_VALIDATOR = Draft202012Validator(json.loads(files('paceon_contracts').joinpath(
    'run.analysis.completed.v1.schema.json').read_text(encoding='utf-8')), format_checker=FormatChecker())

def uuid(value):
    if not isinstance(value, str) or str(UUID(value)) != value:
        raise ValueError("Expected canonical UUID")
    return value

def positive(value):
    if type(value) is not int or not 0 < value <= 9223372036854775807:
        raise ValueError("Expected positive signed 64-bit integer")
    return value

def instant(value):
    if not isinstance(value, str) or datetime.fromisoformat(value.replace('Z', '+00:00')).utcoffset() is None:
        raise ValueError("Expected timestamp with offset")
    return value

def fields(value, names):
    if not isinstance(value, dict) or set(value) != set(names.split()):
        raise ValueError("Unexpected contract fields")

def name_uuid(value):
    return str(UUID(bytes=hashlib.md5(value.encode('utf-8')).digest(), version=3))

def trigger(kind, key, payload, headers):
    if kind not in ('run.ended', 'run.reprocess') or not payload or len(payload) > 900_000:
        raise ValueError("Invalid trigger")
    body = decode(payload)
    when = 'ended_at' if kind == 'run.ended' else 'requested_at'
    fields(body, f'run_id run_session_id user_id reason {when}')
    uuid(body['run_id'])
    positive(body['run_session_id']); positive(body['user_id']); instant(body[when])
    if body['user_id'] > 2147483647 or key != body['run_id'].encode():
        raise ValueError("Trigger identity differs")
    if body['reason'] != ('STREAM_COMPLETE' if kind == 'run.ended' else 'RPE_ARRIVED'):
        raise ValueError("Unsupported backend reason")
    values = {}
    for name, value in headers or ():
        if name in values or value is None:
            raise ValueError("Duplicate or null header")
        values[name] = value.decode('utf-8')
    if not {'schema_version', 'event_id', 'trace_id'} <= values.keys():
        raise ValueError("Missing headers")
    if values['schema_version'] != '1' or not values['trace_id'].strip():
        raise ValueError("Unsupported header version")
    # event_id is assigned by the backend. Do not reconstruct Instant.toString formatting here.
    return {'kind': kind, 'event_id': uuid(values['event_id']), 'payload': body}

RESULT_FIELDS = ('event_type event_version event_id trigger_event_id run_id run_session_id user_id '
                 'input_revision context_revision state_version analysis_generation input_fingerprint '
                 'algo_version config_hash processed_at capabilities result_row model_rows')

def result_event(binding, signal, analysis):
    if analysis['analysis_status'] != 'COMPLETED':
        raise ValueError("Incomplete analysis cannot be published")
    result = {name: binding[name] for name in (
        'run_id', 'run_session_id', 'user_id', 'input_revision', 'context_revision',
        'state_version', 'analysis_generation', 'processed_at')}
    result.update({name: analysis[name] for name in (
        'input_fingerprint', 'algo_version', 'config_hash', 'capabilities', 'result_row', 'model_rows')})
    result.update(event_type='run.analysis.completed', event_version=1,
                  event_id=name_uuid(f"run.analysis.completed:{binding['run_id']}:{binding['analysis_generation']}"),
                  trigger_event_id=signal['event_id'])
    fields(result, RESULT_FIELDS)
    errors = list(RESULT_VALIDATOR.iter_errors(result))
    if errors:
        raise ValueError('Analysis result violates draft schema')
    encoded = canonical(result)
    if len(encoded) > MAX_RESULT_BYTES:
        raise ValueError("Result exceeds draft inline contract; artifact transport needs agreement")
    return result
