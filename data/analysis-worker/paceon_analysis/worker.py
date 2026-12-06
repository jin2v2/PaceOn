"""Restartable single-executor development worker. Shared/production job leases are a port."""
from pathlib import Path
from dataclasses import dataclass
from paceon_contracts.raw_run import RawRunConflict, validate_run_ended
from paceon_contracts.summary import canonical, decode, sha256
from paceon_hadoop.storage import LocalStore
from paceon_analysis.contracts import fields, instant, positive, result_event, uuid

class Pending(Exception):
    pass

class ModelExecutionError(Exception):
    """An unexpected per-job model failure; infrastructure errors remain retryable."""
    pass

class FixtureBindings:
    """Trusted, event-addressed local context. Re-read for pending input; pin before analysis."""
    def __init__(self, path):
        self.path = Path(path)

    def resolve(self, signal):
        data = decode(self.path.read_bytes())
        fields(data, 'bindings')
        if not isinstance(data['bindings'], dict):
            raise ValueError('bindings must be an object')
        binding = data['bindings'].get(signal['event_id'])
        if binding is None:
            raise Pending('WAITING_CONTEXT')
        if not isinstance(binding, dict):
            raise ValueError('binding must be an object')
        fields(binding, 'trigger run_id run_session_id user_id input_revision context_revision state_version '
                        'analysis_generation processed_at batch_ids ended context prior_runs')
        if binding['context'] is None:
            raise Pending('WAITING_CONTEXT')
        if binding['trigger'] != signal:
            raise ValueError('Trusted trigger binding differs')
        uuid(binding['run_id'])
        for field in ('run_session_id', 'user_id', 'input_revision', 'context_revision',
                      'state_version', 'analysis_generation'):
            positive(binding[field])
        instant(binding['processed_at'])
        if any(binding[k] != signal['payload'][k] for k in ('run_id', 'run_session_id', 'user_id')):
            raise ValueError('Trusted run identity differs')
        ids = binding['batch_ids']
        if not isinstance(ids, list) or len(ids) > 100_000 or len(ids) != len(set(ids)):
            raise ValueError('Invalid batch IDs')
        for identifier in ids:
            uuid(identifier)
        ended = validate_run_ended(binding['ended'])
        if ended['run_id'] != binding['run_id'] or ended['user_id'] != binding['user_id']:
            raise ValueError('Trusted end identity differs')
        if not isinstance(binding['prior_runs'], list):
            raise ValueError('Explicit prior history is required')
        return binding

class Spool:
    """Immutable inbox/binding/result/sent records on a persistent local volume."""
    def __init__(self, root):
        self.store = LocalStore(root)

    def put(self, path, value):
        data = canonical(value)
        if not self.store.publish(path, data) and self.store.read(path) != data:
            raise ValueError('Conflicting immutable worker record')
        if self.store.read(path) != data:
            raise OSError('Worker record readback mismatch')

    def get(self, path):
        try:
            return decode(self.store.read(path))
        except FileNotFoundError:
            return None

    def enqueue(self, signal):
        uuid(signal['event_id'])
        self.put(f"inbox/{signal['event_id']}.json", signal)

    def pending(self):
        for name in self.store.list('inbox'):
            if not name.endswith('.json'):
                continue
            if self.get(f'sent/{name}') is None and self.get(f'failed/{name}') is None:
                yield name, self.get(f'inbox/{name}')

def analyze(binding, batches):
    from paceon_model_service.raw_analysis import analyze_raw_input
    from paceon_model_service.context_wire import decode_typed
    from running_model.schemas import RunRecord
    request = {key: binding[key] for key in ('run_id', 'user_id', 'run_session_id', 'input_revision', 'processed_at', 'ended', 'context')}
    request.update(protocol_version=2, input_kind='RUN_RAW_V2', batches=batches)
    prior = [decode_typed(RunRecord, item) for item in binding['prior_runs']]
    return analyze_raw_input(request, prior_runs=prior, include_model_rows=True)

@dataclass
class AnalysisWorker:
    lake: object
    bindings: object
    spool: Spool
    publisher: object

    def process(self, name, signal):
        # A failed Kafka delivery reuses the exact result; it does not recompute using newer context.
        event = self.spool.get(f'results/{name}')
        if event is None:
            binding = self.spool.get(f'bindings/{name}')
            if binding is None:
                binding = self.bindings.resolve(signal)
                self.spool.put(f'bindings/{name}', binding)
            batches = []
            try:
                for batch_id in binding['batch_ids']:
                    batch, _ = self.lake.read_commit(f"commits/{binding['run_id']}/{batch_id}.json")
                    if any(batch[k] != binding[k] for k in ('run_id', 'run_session_id', 'user_id')):
                        raise RawRunConflict('Committed batch owner differs')
                    batches.append(batch)
            except FileNotFoundError as exc:
                raise Pending('WAITING_RAW') from exc
            readiness = self.lake.readiness_for_snapshot(binding['ended'], batches)
            if readiness.status == 'SEQUENCE_MISMATCH':
                raise ValueError('Committed raw sequence differs from declared end')
            if not readiness.ready:
                raise Pending('WAITING_RAW')
            try:
                output = analyze(binding, batches)
            except (ValueError, TypeError, KeyError, OSError, MemoryError):
                # Preserve input classification, I/O retry and process resource failure semantics.
                raise
            except Exception as exc:
                # Quarantine only the calculation boundary, not Kafka/storage/program lifecycle.
                raise ModelExecutionError(type(exc).__name__) from exc
            if output['analysis_status'] == 'WAITING_CONTEXT':
                raise Pending('WAITING_CONTEXT')
            event = result_event(binding, signal, output)
            self.spool.put(f'results/{name}', event)
        self.publisher(event)  # Must return only after Kafka delivery acknowledgement.
        self.spool.put(f'sent/{name}', {'event_id': event['event_id'], 'sha256': sha256(canonical(event))})
        return 'RESULT_PUBLISHED'

    def tick(self):
        counts = {}
        for name, signal in self.spool.pending():
            try:
                status = self.process(name, signal)
            except Pending as exc:
                status = str(exc)
            except ModelExecutionError as exc:
                self.spool.put(f'failed/{name}', {'reason': 'MODEL_EXECUTION_ERROR', 'error_type': str(exc)})
                status = 'QUARANTINED'
            except (ValueError, TypeError, KeyError) as exc:
                self.spool.put(f'failed/{name}', {'reason': 'INVALID_INPUT', 'error_type': type(exc).__name__})
                status = 'QUARANTINED'
            except OSError:
                status = 'RETRY_IO'
            counts[status] = counts.get(status, 0) + 1
        return counts
