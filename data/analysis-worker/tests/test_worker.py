import contextlib
import copy
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

from paceon_analysis.cli import FilePublisher, accept_record, single_executor
from paceon_analysis.contracts import trigger, RESULT_VALIDATOR
from paceon_analysis.fixture import export
from paceon_analysis.worker import AnalysisWorker, FixtureBindings, Spool, analyze
from paceon_contracts.summary import canonical, decode
from paceon_hadoop.raw_lake import RawRunLake
from paceon_hadoop.storage import LocalStore

class WorkerTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name) / 'fixture'
        with contextlib.redirect_stdout(io.StringIO()):
            export(self.root)
        self.signal = decode((self.root/'trigger.json').read_bytes())
        self.bindings = decode((self.root/'bindings.json').read_bytes())
        self.binding = self.bindings['bindings'][self.signal['event_id']]
        self.lake = RawRunLake(LocalStore(self.root/'lake'))
        self.spool = Spool(self.root/'test-state')
        self.spool.enqueue(self.signal)
        self.events = []
        self.worker = AnalysisWorker(self.lake, FixtureBindings(self.root/'bindings.json'), self.spool, self.events.append)

    def save_bindings(self):
        (self.root/'bindings.json').write_bytes(canonical(self.bindings))

    def test_full_model_output_and_same_event_replay_are_stable(self):
        self.assertEqual(self.worker.tick(), {'RESULT_PUBLISHED': 1})
        result = self.events[0]
        RESULT_VALIDATOR.validate(result)
        self.assertEqual(result['result_row']['distance_m'], 7.5)
        self.assertIn('snapshots', result['model_rows'])
        self.assertEqual(result['model_rows']['current']['user_id'], '7')
        self.assertNotIn('report_status', result)
        self.spool.enqueue(copy.deepcopy(self.signal))
        self.assertEqual(self.worker.tick(), {})
        self.assertEqual(len(self.events), 1)

    def test_end_before_raw_survives_restart_and_resumes_same_snapshot(self):
        batch_id = self.binding['batch_ids'][0]
        commit = self.root/'lake'/'commits'/self.binding['run_id']/f'{batch_id}.json'
        original = commit.read_bytes()
        commit.unlink()
        self.assertEqual(self.worker.tick(), {'WAITING_RAW': 1})
        self.assertEqual(self.events, [])
        commit.write_bytes(original)
        self.worker.spool = Spool(self.root/'test-state')
        self.assertEqual(self.worker.tick(), {'RESULT_PUBLISHED': 1})

    def test_missing_context_is_not_pinned_until_available(self):
        original = self.binding['context']
        self.binding['context'] = None
        self.save_bindings()
        self.assertEqual(self.worker.tick(), {'WAITING_CONTEXT': 1})
        self.binding['context'] = original
        self.save_bindings()
        self.assertEqual(self.worker.tick(), {'RESULT_PUBLISHED': 1})

    def test_kafka_delivery_failure_replays_durable_result_without_model_or_context(self):
        self.worker.publisher = Mock(side_effect=OSError('delivery failed'))
        self.assertEqual(self.worker.tick(), {'RETRY_IO': 1})
        self.worker.publisher = self.events.append
        (self.root/'bindings.json').unlink()
        with patch('paceon_analysis.worker.analyze', side_effect=AssertionError('must reuse result')):
            self.assertEqual(self.worker.tick(), {'RESULT_PUBLISHED': 1})

    def test_sent_marker_failure_republishes_same_event_id(self):
        original = self.spool.put
        def fail_sent(path, value):
            if path.startswith('sent/'):
                raise OSError('crash after broker delivery')
            original(path, value)
        with patch.object(self.spool, 'put', side_effect=fail_sent):
            self.assertEqual(self.worker.tick(), {'RETRY_IO': 1})
        self.assertEqual(self.worker.tick(), {'RESULT_PUBLISHED': 1})
        self.assertEqual(self.events[0], self.events[1])

    def test_snapshot_context_is_pinned_while_raw_is_pending(self):
        self.binding['batch_ids'].append('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa')
        self.save_bindings()
        self.assertEqual(self.worker.tick(), {'WAITING_RAW': 1})
        self.binding['batch_ids'].pop()
        self.binding['context']['rpe_cr10'] = 8
        self.save_bindings()
        self.assertEqual(self.worker.tick(), {'WAITING_RAW': 1})

    def test_owner_mismatch_is_quarantined_without_result(self):
        self.binding['run_session_id'] = 43
        self.save_bindings()
        self.assertEqual(self.worker.tick(), {'QUARANTINED': 1})
        self.assertEqual(self.worker.tick(), {})
        self.assertEqual(self.events, [])

    def test_out_of_range_sequence_is_terminal_not_pending(self):
        self.binding['ended']['last_sequence'] = 5
        self.save_bindings()
        self.assertEqual(self.worker.tick(), {'QUARANTINED': 1})

    def test_context_free_job_does_not_block_another_job(self):
        second = copy.deepcopy(self.signal)
        second['event_id'] = '99999999-9999-4999-8999-999999999999'
        self.spool.enqueue(second)
        self.assertEqual(self.worker.tick(), {'RESULT_PUBLISHED': 1, 'WAITING_CONTEXT': 1})

    def test_reprocess_pins_a_new_generation_and_changes_result(self):
        self.worker.tick()
        second = copy.deepcopy(self.signal)
        second.update(kind='run.reprocess', event_id='99999999-9999-4999-8999-999999999999')
        second['payload']['requested_at'] = second['payload'].pop('ended_at')
        second['payload']['reason'] = 'RPE_ARRIVED'
        binding = copy.deepcopy(self.binding)
        binding.update(trigger=second, analysis_generation=2, context_revision=2)
        binding['context']['rpe_cr10'] = 8
        self.bindings['bindings'][second['event_id']] = binding
        self.save_bindings()
        self.spool.enqueue(second)
        self.assertEqual(self.worker.tick(), {'RESULT_PUBLISHED': 1})
        self.assertNotEqual(self.events[0]['event_id'], self.events[1]['event_id'])
        self.assertNotEqual(self.events[0]['input_fingerprint'], self.events[1]['input_fingerprint'])
        self.assertEqual(self.events[1]['result_row']['report_json']['rpe']['value'], 8)

    def test_backend_headers_contract_and_duplicate_headers(self):
        body = canonical(self.signal['payload'])
        headers = [('event_id', self.signal['event_id'].encode()), ('schema_version', b'1'), ('trace_id', b'test')]
        self.assertEqual(trigger('run.ended', self.signal['payload']['run_id'].encode(), body, headers), self.signal)
        for key, values in [(b'wrong-key', headers), (self.signal['payload']['run_id'].encode(), headers+headers[:1])]:
            with self.assertRaises(ValueError):
                trigger('run.ended', key, body, values)

    def test_ingestion_failure_cannot_ack_and_quarantine_keeps_invalid_bytes(self):
        record = Mock()
        record.topic.return_value = 'paceon.dev.run.ended'
        record.partition.return_value = 0
        record.offset.return_value = 1
        record.key.return_value = b'bad'
        record.value.return_value = b'invalid-json'
        record.headers.return_value = []
        with patch.object(self.spool, 'put', side_effect=OSError('disk full')):
            with self.assertRaises(OSError):
                accept_record(self.spool, record, {'paceon.dev.run.ended': 'run.ended'})
        accept_record(self.spool, record, {'paceon.dev.run.ended': 'run.ended'})
        self.assertEqual(len(self.spool.store.list('quarantine')), 1)

    def test_changed_trigger_body_with_same_id_is_not_silently_replaced(self):
        changed = copy.deepcopy(self.signal)
        changed['payload']['user_id'] = 8
        with self.assertRaises(ValueError):
            self.spool.enqueue(changed)

    def test_second_process_cannot_take_executor_lock(self):
        with single_executor(self.root/'locked'):
            with self.assertRaises(OSError):
                with single_executor(self.root/'locked'):
                    pass

    def test_unexpected_model_failure_is_quarantined_and_next_job_survives_restart(self):
        second = copy.deepcopy(self.signal)
        second['event_id'] = '99999999-9999-4999-8999-999999999999'
        binding = copy.deepcopy(self.binding)
        binding.update(trigger=second, analysis_generation=2)
        self.bindings['bindings'][second['event_id']] = binding
        self.save_bindings()
        for index, error in enumerate((IndexError, AttributeError, ZeroDivisionError, RuntimeError)):
            with self.subTest(error=error):
                spool = Spool(self.root/f'model-error-{index}')
                spool.enqueue(self.signal)
                spool.enqueue(second)
                published = []
                worker = AnalysisWorker(self.lake, self.worker.bindings, spool, published.append)
                def calculate(binding, batches):
                    if binding['analysis_generation'] == 1:
                        raise error('model failed')
                    return analyze(binding, batches)
                with patch('paceon_analysis.worker.analyze', side_effect=calculate):
                    self.assertEqual(worker.tick(), {'QUARANTINED': 1, 'RESULT_PUBLISHED': 1})
                self.assertEqual(len(published), 1)
                self.assertEqual(spool.get(f"failed/{self.signal['event_id']}.json"),
                                 {'reason': 'MODEL_EXECUTION_ERROR', 'error_type': error.__name__})
                worker.spool = Spool(self.root/f'model-error-{index}')
                with patch('paceon_analysis.worker.analyze', side_effect=AssertionError('must not rerun')):
                    self.assertEqual(worker.tick(), {})

    def test_model_io_failure_retries_and_memory_exhaustion_is_not_quarantined(self):
        with patch('paceon_analysis.worker.analyze', side_effect=OSError('temporary I/O')):
            self.assertEqual(self.worker.tick(), {'RETRY_IO': 1})
        with patch('paceon_analysis.worker.analyze', side_effect=MemoryError('out of memory')):
            with self.assertRaises(MemoryError):
                self.worker.tick()
        self.assertIsNone(self.spool.get(f"failed/{self.signal['event_id']}.json"))
        self.assertEqual(self.worker.tick(), {'RESULT_PUBLISHED': 1})

if __name__ == '__main__':
    unittest.main()
