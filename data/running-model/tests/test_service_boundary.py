from __future__ import annotations

import unittest

from running_model.adapter_run_raw import (
    RawBatchAdapterError,
    adapt_run_raw_batches,
    adapt_run_raw_messages,
    unpack_run_raw_batches,
)
from running_model.adapter_watch import SessionMeta
from running_model.fixtures import runner_a_state, runner_a_watch_scenarios
from running_model.pipeline import process_run_full
from running_model.schemas import RunKind
from running_model.service_projection import completed_analysis
from running_model.session_builder import build_session


def service_messages(messages):
    result = []
    for message in messages:
        mapped = {
            "sequence": message["sequence"], "sent_at_ms": message["sentAt"], "state": message["state"],
            "heart_rate": None if message.get("heartRate") is None else {
                "value": message["heartRate"]["value"], "sampled_at_ms": message["heartRate"]["sampledAt"],
                "status": message["heartRate"].get("status"), "provider": None, "provider_status": None,
            },
            "pace": None if message.get("pace") is None else {
                "seconds_per_km": message["pace"]["secondsPerKm"], "sampled_at_ms": message["pace"]["sampledAt"],
            },
            "speed": None if message.get("speed") is None else {
                "meters_per_second": message["speed"]["metersPerSecond"],
                "sampled_at_ms": message["speed"]["sampledAt"],
            },
            "distance": None if message.get("distance") is None else {
                "meters": message["distance"]["meters"], "calculated_at_ms": message["distance"]["calculatedAt"],
            },
            "location": None,
        }
        result.append(mapped)
    return result


class ServiceBoundaryTest(unittest.TestCase):
    def test_run_raw_messages_reach_full_model_and_service_projection(self):
        state = runner_a_state()
        prescription = build_session(30, "Z4", state, prescription_id="p-service")
        watch, rpe = runner_a_watch_scenarios(prescription)["s1_fast_t_pauses"]
        run_id = watch[0]["sessionId"]
        meta = SessionMeta(user_id="7", kind=RunKind.DAILY, tz_offset_min=540,
                           prescription_id=prescription.prescription_id, rpe_cr10=rpe)
        run = adapt_run_raw_messages(run_id, service_messages(watch), meta)
        output = process_run_full(state, run, prescription)
        prepared = completed_analysis(output, input_revision=1, input_fingerprint="a" * 64)
        self.assertEqual(prepared["analysis_status"], "COMPLETED")
        self.assertEqual(prepared["capabilities"]["heart_rate"], "COMPLETED")
        self.assertEqual(prepared["run_id"], run_id)
        self.assertEqual(prepared["report_json"]["provenance"]["input_fingerprint"], "a" * 64)
        self.assertGreater(prepared["run_record"]["distance_m"], 0)

    def test_duplicate_sequence_is_rejected_before_model(self):
        messages = [
            {"sequence": 1, "sent_at_ms": 1, "state": "ACTIVE"},
            {"sequence": 1, "sent_at_ms": 2, "state": "ENDING"},
        ]
        with self.assertRaises(ValueError):
            adapt_run_raw_messages("11111111-1111-4111-8111-111111111111", messages, SessionMeta(user_id="7"))

    def test_batches_are_unpacked_deduplicated_and_ordered_before_model(self):
        state = runner_a_state()
        prescription = build_session(30, "Z4", state, prescription_id="p-batch")
        watch, rpe = runner_a_watch_scenarios(prescription)["s1_fast_t_pauses"]
        run_id = watch[0]["sessionId"]
        messages = service_messages(watch)
        split = len(messages) // 2

        def raw_batch(chunk, event_id):
            return {
                "event_id": event_id,
                "event_version": 2,
                "run_id": run_id,
                "user_id": 7,
                "chunk_id": event_id,
                "seq_from": chunk[0]["sequence"],
                "seq_to": chunk[-1]["sequence"],
                "messages": chunk,
                "received_at": "2026-09-15T00:00:00Z",
            }

        first = raw_batch(messages[:split], "11111111-1111-4111-8111-111111111111")
        second = raw_batch(messages[split:], "22222222-2222-4222-8222-222222222222")
        flattened = unpack_run_raw_batches(
            run_id,
            [second, first, first],
            last_sequence=messages[-1]["sequence"],
            total_sample_count=len(messages),
        )
        self.assertEqual(
            [message["sequence"] for message in flattened],
            list(range(messages[0]["sequence"], messages[-1]["sequence"] + 1)),
        )
        meta = SessionMeta(
            user_id="7",
            kind=RunKind.DAILY,
            tz_offset_min=540,
            prescription_id=prescription.prescription_id,
            rpe_cr10=rpe,
        )
        run = adapt_run_raw_batches(
            run_id,
            [second, first, first],
            meta,
            last_sequence=messages[-1]["sequence"],
            total_sample_count=len(messages),
        )
        self.assertEqual(run.run_id, run_id)
        self.assertGreater(run.distance_m, 0)

    def test_batch_gap_conflict_and_foreign_run_are_rejected(self):
        run_id = "11111111-1111-4111-8111-111111111111"

        def raw_batch(sequence, sent_at=1):
            return {
                "event_version": 2,
                "run_id": run_id,
                "user_id": 7,
                "seq_from": sequence,
                "seq_to": sequence,
                "messages": [{"sequence": sequence, "sent_at_ms": sent_at, "state": "ACTIVE"}],
            }

        with self.assertRaisesRegex(RawBatchAdapterError, "missing"):
            unpack_run_raw_batches(run_id, [raw_batch(1), raw_batch(3)], last_sequence=3, total_sample_count=3)
        with self.assertRaisesRegex(RawBatchAdapterError, "conflicting"):
            unpack_run_raw_batches(
                run_id,
                [raw_batch(1), raw_batch(1, sent_at=2)],
                last_sequence=1,
                total_sample_count=1,
            )
        foreign = raw_batch(1)
        foreign["run_id"] = "33333333-3333-4333-8333-333333333333"
        with self.assertRaisesRegex(RawBatchAdapterError, "another run"):
            unpack_run_raw_batches(run_id, [foreign], last_sequence=1, total_sample_count=1)


if __name__ == "__main__":
    unittest.main()
