"""저장 설계 v0.2 연결 검증 — Row ↔ DDL 컬럼 일치, 리포트/상태 JSON 골격, 멱등성, 주간 통계, 버전 해시."""

from __future__ import annotations

import dataclasses
import json
import re
import unittest
from datetime import date, datetime, timedelta
from pathlib import Path

from running_model.adapter_watch import SessionMeta, adapt_watch_stream
from running_model.config import DEFAULT_CONFIG as cfg, Config
from running_model.fixtures import RUNNER_A_PROFILE, make_run, runner_a_state, runner_a_tests, runner_a_watch_scenarios
from running_model.pipeline import (
    initial_state_output,
    process_run_full,
    rebuild_outputs,
    report_ready_payload,
    weekly_stats_from_outputs,
)
from running_model.records import (
    ModelVersionRow,
    PrescriptionRow,
    PrescriptionSegmentRow,
    RunComplianceRow,
    RunConditionRow,
    RunMetricsRow,
    RunnerStateCurrentRow,
    RunnerStateSnapshotRow,
    RunRecordRow,
    RunReportRow,
    RunSegmentActualRow,
    UserStatsWeeklyRow,
    json_ready,
    model_version_row,
    prescription_rows,
)
from running_model.schemas import RunKind
from running_model.session_builder import build_session
from running_model.versioning import ALGO_VERSION, config_hash, config_json

ROOT = Path(__file__).resolve().parents[1]
SCHEMA_SQL = (ROOT / "sql" / "schema.sql").read_text(encoding="utf-8")
CONTRACTS = ROOT / "contracts"

TABLE_FOR_ROW = {
    PrescriptionRow: "prescriptions", PrescriptionSegmentRow: "prescription_segments",
    RunRecordRow: "run_records", RunSegmentActualRow: "run_segments_actual", RunComplianceRow: "run_compliance",
    RunConditionRow: "run_condition", RunMetricsRow: "run_metrics", RunnerStateSnapshotRow: "runner_state_snapshots",
    RunnerStateCurrentRow: "runner_state_current", RunReportRow: "run_reports", UserStatsWeeklyRow: "user_stats_weekly",
    ModelVersionRow: "model_versions",
}
CONSTRAINT_PREFIXES = ("primary key", "constraint", "check", "unique", "foreign key")


def ddl_columns(sql: str) -> dict[str, list[str]]:
    tables: dict[str, list[str]] = {}
    for m in re.finditer(r"create table (\w+) \((.*?)\n\);", sql, re.S):
        cols = []
        for line in m.group(2).splitlines():
            line = line.strip().rstrip(",")
            if not line or line.startswith("--") or line.lower().startswith(CONSTRAINT_PREFIXES):
                continue
            cols.append(line.split()[0])
        tables[m.group(1)] = cols
    return tables


def scenario_output(name: str = "s1_fast_t_pauses"):
    state = runner_a_state().replace(last_run_at=date(2026, 9, 12))
    rx = build_session(30, "Z4", state, cfg, prescription_id="p-a-30z4")
    msgs, rpe = runner_a_watch_scenarios(rx)[name]
    meta = SessionMeta(user_id="runner-a", kind=RunKind.DAILY, tz_offset_min=540, prescription_id=rx.prescription_id, rpe_cr10=rpe)
    run = adapt_watch_stream(msgs, meta, cfg=cfg)
    return state, rx, run, process_run_full(state, run, rx, prior_runs=(), cfg=cfg, processed_at=datetime(2026, 9, 10, 10))


class DdlConsistencyTest(unittest.TestCase):
    def test_all_design_tables_exist(self) -> None:
        tables = ddl_columns(SCHEMA_SQL)
        expected = {"users", "user_profile_history", "consents", "runs", "phone_events", "prescriptions",
                    "prescription_segments", "test_sessions", "run_records", "run_segments_actual", "run_compliance",
                    "run_condition", "run_metrics", "runner_state_snapshots", "runner_state_current", "run_reports",
                    "report_interactions", "user_stats_weekly", "model_versions", "reprocess_jobs"}
        self.assertEqual(expected, set(tables))

    def test_row_fields_match_ddl_columns(self) -> None:
        tables = ddl_columns(SCHEMA_SQL)
        for row_cls, table in TABLE_FOR_ROW.items():
            with self.subTest(table=table):
                fields = [f.name for f in dataclasses.fields(row_cls)]
                self.assertEqual(set(fields), set(tables[table]), msg=f"{row_cls.__name__} vs {table}")


class RowValueTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.state, cls.rx, cls.record, cls.out = scenario_output()

    def test_run_record_row(self) -> None:
        r = self.out.run_record.to_row()
        self.assertEqual(r["run_id"], "run-s1")
        self.assertEqual(r["algo_version"], ALGO_VERSION)
        self.assertEqual(r["duration_s"], 1799)
        self.assertEqual(r["elapsed_s"], 1869)
        self.assertEqual(r["pause_count_user"], 1)
        self.assertEqual(r["pause_count_auto"], 1)
        self.assertEqual(r["pause_total_s"], 70)
        self.assertEqual(r["hr_quality"], "ok")
        self.assertEqual(r["gps_quality"], "ok")
        self.assertEqual(r["pre_run_hr"], 88)
        self.assertEqual(r["processed_at"], datetime(2026, 9, 10, 10))

    def test_segment_compliance_condition_metrics_rows(self) -> None:
        segs = [s.to_row() for s in self.out.segments_actual]
        self.assertEqual([s["segment_idx"] for s in segs], [0, 1, 2])
        self.assertEqual(segs[1]["label"], "T")
        self.assertEqual(segs[1]["planned_pace_sec_km"], 305)
        self.assertTrue(segs[1]["passed"])
        self.assertEqual(segs[2]["user_pauses"], 1)
        self.assertEqual(segs[0]["alignment"], "planned")
        c = self.out.compliance.to_row()
        self.assertEqual((c["score"], c["label"], c["direction_tags"], c["rpe_used"]), (100.0, "계획대로", (), 6))
        d = self.out.condition.to_row()
        self.assertEqual(d["label"], "조금 높음")
        self.assertAlmostEqual(d["hr_cost_ratio"], 1.033, delta=0.002)
        self.assertFalse(d["excluded_from_vdot"])
        m = self.out.metrics.to_row()
        self.assertAlmostEqual(m["srpe_load"], 6 * 1799 / 60, delta=0.1)
        self.assertGreater(m["trimp_edwards"], 0)
        self.assertEqual(m["steady_split_count"], len(self.out.delta.analysis.steady_splits))

    def test_snapshot_and_current(self) -> None:
        self.assertEqual([s.source_kind for s in self.out.snapshots], ["run_update"])
        snap = self.out.snapshots[-1].to_row()
        self.assertEqual(snap["user_id"], "runner-a")
        self.assertEqual(snap["source_run_id"], "run-s1")
        self.assertEqual(snap["config_hash"], config_hash(cfg))
        self.assertEqual(snap["vdot"], round(self.out.state_after.vdot, 1))
        self.assertAlmostEqual(snap["hr_vo2_a"], -34.29, delta=0.01)
        self.assertEqual(self.out.current.snapshot_id, self.out.snapshots[-1].snapshot_id)
        sj = self.out.current.state_json
        self.assertEqual(len(sj["zones"]), 5)
        self.assertEqual(sj["zones"][3]["hr_bpm"], [165, 173])
        self.assertEqual(sj["race_equiv"]["5k"], 24 * 60 + 3)
        self.assertEqual(sj["hrmax_source"], "observed")
        # 이 러닝(5.24km)이 30일 최장이 되어 캡이 5.0×1.1 → 5.24×1.1 로 오른다 (§6.5 관찰)
        self.assertEqual(sj["max_session_km"], round(self.record.distance_m / 1000 * 1.1, 2))
        self.assertEqual(sj["longest_30d_km"], round(self.record.distance_m / 1000, 2))
        json.dumps(json_ready(self.out.current.to_row()), ensure_ascii=False)  # JSON 직렬화 가능

    def test_report_json_skeleton(self) -> None:
        rep = self.out.report.report_json
        expected_keys = ["run_id", "algo_version", "verdict", "summary", "segments", "splits", "pauses",
                         "chart_series", "km_splits", "best_km_split", "condition", "level", "next", "data_notes",
                         "rpe"]
        self.assertEqual(list(rep.keys()), expected_keys)
        self.assertEqual(rep["verdict"], {"label": "계획대로", "score": 100.0, "reason_keys": ["all_segments_in_range"], "tags": []})
        self.assertEqual(rep["summary"]["duration_s"], 1799)
        self.assertEqual(rep["summary"]["elapsed_s"], 1869)
        self.assertEqual(rep["segments"][0]["tol"], [-0.03, 0.15])
        self.assertEqual(rep["segments"][0]["zone"], "Z1")
        self.assertEqual(rep["segments"][1]["zone"], "Z4")
        self.assertEqual(len(rep["splits"]), 29)
        self.assertEqual(rep["splits"][0]["segment_idx"], 0)
        self.assertEqual(rep["splits"][10]["segment_idx"], 1)
        self.assertEqual(rep["pauses"], [{"start_active_s": 300, "duration_s": 22, "type": "auto"},
                                         {"start_active_s": 1410, "duration_s": 47, "type": "user"}])
        # 그래프 전용 5초 시계열. 1분 스플릿과 같은 활동 시간축이다
        chart = rep["chart_series"]
        self.assertEqual(len(chart), rep["summary"]["duration_s"] // 5)
        self.assertEqual([p["t"] for p in chart[:3]], [5, 10, 15])
        self.assertEqual(set(chart[0]), {"t", "pace", "hr"})
        self.assertTrue(all(isinstance(p["pace"], int) for p in chart))
        # 5241m → FULL 5개, 남은 241m(PARTIAL)는 후보가 아니다 (analysis-contract §19)
        self.assertEqual([s["index"] for s in rep["km_splits"]], [1, 2, 3, 4, 5])
        for prev, cur in zip(rep["km_splits"], rep["km_splits"][1:]):
            self.assertEqual(prev["end_active_s"], cur["start_active_s"])
        best = rep["best_km_split"]
        self.assertEqual(best["pace_sec_km"], min(s["pace_sec_km"] for s in rep["km_splits"]))
        self.assertEqual(best["split_index"], 3)  # 3·4 동률 → 먼저 끝난 3
        self.assertLess(best["pace_sec_km"], rep["summary"]["avg_pace_sec_km"])
        self.assertTrue(best["ended_at"].endswith("Z"))
        self.assertEqual(rep["condition"]["label"], "조금 높음")
        self.assertEqual(rep["condition"]["reason_key"], "hr_slightly_above_usual")
        self.assertEqual(set(rep["level"]) >= {"vdot_before", "vdot_after", "band", "changed", "race_equiv_before", "race_equiv_after"}, True)
        self.assertEqual(set(rep["level"]["race_equiv_before"]), {"5k", "10k"})
        self.assertFalse(rep["level"]["changed"])
        self.assertEqual(rep["next"]["max_session_km"], round(self.record.distance_m / 1000 * 1.1, 2))
        self.assertEqual(rep["next"]["next_test_due"], "2026-10-05")
        self.assertEqual(rep["next"]["days_to_test"], (date(2026, 10, 5) - date(2026, 9, 10)).days)
        self.assertEqual(rep["next"]["week_sessions"], 1)
        self.assertEqual(rep["rpe"], {"value": 6, "asked": False})
        self.assertIn("alignment_planned", rep["data_notes"])
        json.dumps(rep, ensure_ascii=False)

    def test_report_ready_payload_matches_contract(self) -> None:
        schema = json.loads((CONTRACTS / "run.report.ready.schema.json").read_text(encoding="utf-8"))
        payload = report_ready_payload(self.out)
        self.assertEqual(set(payload), set(schema["required"]))
        self.assertEqual(payload["label"], "계획대로")

    def test_idempotent_same_input_same_rows(self) -> None:
        again = process_run_full(self.state, self.record, self.rx, prior_runs=(), cfg=cfg, processed_at=datetime(2026, 9, 10, 10))
        self.assertEqual(again.run_record, self.out.run_record)
        self.assertEqual(again.snapshots, self.out.snapshots)
        self.assertEqual(again.report, self.out.report)
        self.assertEqual(again.current, self.out.current)


class PrescriptionRowTest(unittest.TestCase):
    def test_zone_and_built_zone_mapping(self) -> None:
        p = build_session(20, "Z4", runner_a_state(), cfg, prescription_id="p20")
        row, segs = prescription_rows(p)
        r = row.to_row()
        self.assertEqual((r["zone"], r["built_zone"]), ("Z4", "Z2"))  # C1 강등
        self.assertEqual(r["available_min"], 20)
        self.assertFalse(r["started"])
        self.assertEqual(r["algo_version"], ALGO_VERSION)
        self.assertEqual(r["config_hash"], config_hash(cfg))
        self.assertEqual(set(r["state_snapshot"]), {"vdot", "hrmax", "longest_30d_km", "weekly_km_prev", "weekly_km_cur"})
        self.assertEqual([s.segment_idx for s in segs], [0])
        self.assertEqual(segs[0].pace_sec_km, 366)


class VersioningTest(unittest.TestCase):
    def test_hash_is_stable_and_sensitive(self) -> None:
        self.assertEqual(config_hash(cfg), config_hash(Config()))
        self.assertEqual(len(config_hash(cfg)), 16)
        self.assertNotEqual(config_hash(cfg), config_hash(dataclasses.replace(cfg, EMA_ALPHA=0.2)))
        row = model_version_row(cfg, notes="initial")
        self.assertEqual(row.algo_version, ALGO_VERSION)
        self.assertEqual(row.config_json["COMPLIANCE_TOL"]["WU"], [-0.03, 0.15, 0.8])
        json.dumps(config_json(cfg), ensure_ascii=False)


class RebuildAndStatsTest(unittest.TestCase):
    def test_rebuild_outputs_and_weekly_stats(self) -> None:
        tests = runner_a_tests()  # 9/1, 9/4, 9/7
        init = initial_state_output(RUNNER_A_PROFILE, tests, cfg)
        self.assertEqual(init.snapshot.source_kind, "test_init")
        self.assertEqual(init.snapshot.source_run_id, "A-R3")
        rx = build_session(30, "Z2", init.state, cfg, prescription_id="p1")
        segs = [(s.minutes * 60, 1000.0 / s.pace_sec_km, 146) for s in rx.segments]
        run1 = make_run("d1", RunKind.DAILY, datetime(2026, 9, 9, 7), segs, rpe=3, prescription_id="p1")
        run2 = make_run("d2", RunKind.DAILY, datetime(2026, 9, 11, 7), segs, rpe=4, prescription_id="p1")
        result = rebuild_outputs("runner-a", date(2026, 9, 13), RUNNER_A_PROFILE, tests + [run1, run2], [rx], cfg)
        self.assertEqual([o.run_id for o in result.run_outputs], ["d1", "d2"])
        self.assertEqual(result.final.snapshot.source_kind, "rebuild")
        self.assertIsNone(result.final.snapshot.source_run_id)
        self.assertAlmostEqual(result.final.state.vdot, result.run_outputs[-1].state_after.vdot)
        snapshots = [init.snapshot] + [s for o in result.run_outputs for s in o.snapshots] + [result.final.snapshot]
        week = weekly_stats_from_outputs("runner-a", date(2026, 9, 7), tests + [run1, run2], result.run_outputs, snapshots,
                                         init.state.hrmax, cfg=cfg)
        r = week.to_row()
        self.assertEqual(r["sessions"], 3)  # 9/7 R3 + d1 + d2
        self.assertAlmostEqual(r["distance_km"], (tests[2].distance_m + run1.distance_m + run2.distance_m) / 1000, delta=0.01)
        self.assertEqual(r["compliance_counts"], {"계획대로": 2})
        self.assertEqual(r["compliance_rate"], 1.0)
        self.assertEqual(set(r["zone_time_share"]), {"Z2"})
        self.assertTrue(r["retest_in_week"])  # 9/7 12분 테스트 마커
        self.assertEqual(r["vdot_week_end"], round(result.run_outputs[-1].state_after.vdot, 1))
        self.assertIsNotNone(r["pace_at_easy_hr_sec_km"])
        self.assertGreater(r["srpe_load_sum"], 0)
        self.assertEqual(r["week_start"], date(2026, 9, 7))
        prev = weekly_stats_from_outputs("runner-a", date(2026, 8, 31), tests + [run1, run2], result.run_outputs, snapshots,
                                         init.state.hrmax, cfg=cfg)
        self.assertEqual(prev.sessions, 2)  # 9/1 R1, 9/4 R2
        self.assertIsNone(prev.vdot_week_end)  # 그 주에는 아직 스냅샷 없음

    def test_detrain_adjust_snapshot_emitted(self) -> None:
        state = runner_a_state().replace(last_run_at=date(2026, 9, 7))
        run = make_run("late", RunKind.DAILY, datetime(2026, 10, 5, 7), [(300, 2.5, (120, 148)), (600, 2.5, 148)], rpe=3)
        out = process_run_full(state, run, None, prior_runs=(), cfg=cfg)
        self.assertEqual([s.source_kind for s in out.snapshots], ["detrain_adjust", "run_update"])
        self.assertAlmostEqual(out.snapshots[0].vdot, round(40.1 * 0.96, 1))
        self.assertIn("detraining_applied:4w", out.report.report_json["data_notes"])


if __name__ == "__main__":
    unittest.main()
