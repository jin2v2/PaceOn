"""contracts/*.schema.json 이 파싱되고, 합성 워치 메시지·이벤트가 계약의 required/enum 을 만족하는지."""

from __future__ import annotations

import json
import unittest
from pathlib import Path

from running_model.adapter_watch import END_STATES, PAUSE_STATES, PRE_STATES, SEGMENT_EVENT_TYPES
from running_model.fixtures import runner_a_state, runner_a_watch_scenarios
from running_model.session_builder import build_session

CONTRACTS = Path(__file__).resolve().parents[1] / "contracts"


def load(name: str) -> dict:
    return json.loads((CONTRACTS / name).read_text(encoding="utf-8"))


class ContractTest(unittest.TestCase):
    def test_all_topic_schemas_present_and_valid_json(self) -> None:
        names = {p.name for p in CONTRACTS.glob("*.schema.json")}
        self.assertEqual(names, {"watch_message.schema.json", "phone_event.schema.json", "run.raw.schema.json",
                                 "run.ended.schema.json", "run.reprocess.schema.json", "run.report.ready.schema.json"})
        for n in names:
            schema = load(n)
            self.assertEqual(schema["type"], "object")
            self.assertTrue(schema["required"])

    def test_watch_state_enum_matches_adapter(self) -> None:
        states = set(load("watch_message.schema.json")["properties"]["state"]["enum"])
        self.assertEqual(states, PRE_STATES | {"ACTIVE"} | PAUSE_STATES | END_STATES)

    def test_phone_event_types_match_adapter(self) -> None:
        types = set(load("phone_event.schema.json")["properties"]["type"]["enum"])
        self.assertEqual(types, SEGMENT_EVENT_TYPES)

    def test_synthetic_messages_satisfy_watch_contract(self) -> None:
        schema = load("watch_message.schema.json")
        rx = build_session(30, "Z4", runner_a_state(), prescription_id="p")
        msgs, _ = runner_a_watch_scenarios(rx)["s1_fast_t_pauses"]
        required = set(schema["required"])
        enum = set(schema["properties"]["state"]["enum"])
        for m in msgs:
            self.assertTrue(required <= set(m))
            self.assertIn(m["state"], enum)
            for field in ("heartRate", "pace", "speed", "distance"):
                sub = m.get(field)
                if sub is not None:
                    self.assertTrue(set(schema["properties"][field]["required"]) <= set(sub), field)

    def test_run_raw_references_watch_message(self) -> None:
        raw = load("run.raw.schema.json")
        self.assertEqual(raw["properties"]["messages"]["items"]["$ref"], "watch_message.schema.json")
        self.assertEqual(set(load("run.ended.schema.json")["properties"]["reason"]["enum"]), {"phone_ended", "timeout"})
        self.assertEqual(set(load("run.reprocess.schema.json")["properties"]["reason"]["enum"]),
                         {"rpe_arrived", "late_chunk", "algo_change", "manual"})


if __name__ == "__main__":
    unittest.main()
