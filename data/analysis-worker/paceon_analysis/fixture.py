"""Export sanitized backend-shaped trigger, trusted context, current raw lake and real model result."""
import argparse
from pathlib import Path
from paceon_contracts.summary import canonical
from paceon_hadoop.raw_lake import RawRunLake
from paceon_hadoop.storage import LocalStore
from paceon_model_service.raw_fixture import request_fixture
from .contracts import name_uuid, trigger
from .worker import AnalysisWorker, FixtureBindings, Spool
from .cli import FilePublisher

def export(root):
    root = Path(root)
    if root.exists() and any(root.iterdir()):
        raise ValueError('Fixture output directory must be empty')
    root.mkdir(parents=True, exist_ok=True)
    request = request_fixture()
    payload = {key: request[key] for key in ('run_id', 'run_session_id', 'user_id')}
    payload.update(ended_at=request['ended']['ended_at'], reason='STREAM_COMPLETE')
    event_id = name_uuid(f"run.ended:{payload['run_id']}:{payload['ended_at']}")
    signal = trigger('run.ended', payload['run_id'].encode(), canonical(payload),
                     [('event_id', event_id.encode()), ('trace_id', b'local-fixture'), ('schema_version', b'1')])
    binding = {key: request[key] for key in ('run_id', 'run_session_id', 'user_id', 'input_revision', 'processed_at', 'ended', 'context')}
    binding.update(trigger=signal, context_revision=1, state_version=1, analysis_generation=1,
                   prior_runs=[], batch_ids=[batch['batch_id'] for batch in request['batches']])
    (root/'bindings.json').write_bytes(canonical({'bindings': {event_id: binding}}))
    (root/'trigger.json').write_bytes(canonical(signal))
    lake = RawRunLake(LocalStore(root/'lake'))
    for batch in request['batches']:
        lake.ingest(batch)
    spool = Spool(root/'state')
    spool.enqueue(signal)
    worker = AnalysisWorker(lake, FixtureBindings(root/'bindings.json'), spool, FilePublisher(root/'outbox'))
    assert worker.tick() == {'RESULT_PUBLISHED': 1}
    print(root/'outbox')

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('output', type=Path)
    export(parser.parse_args().output)
