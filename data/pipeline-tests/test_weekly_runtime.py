from copy import deepcopy
import tempfile
import unittest

import pyarrow as pa
import pyarrow.parquet as pq

from app_samples import events
from paceon_hadoop.storage import LocalStore
from paceon_hadoop.summary_lake import SummaryLake
from paceon_observability import Reporter
from paceon_spark.weekly import run_batch

try:
    import pyspark
except ImportError:
    pyspark = None


def read_rows(store, batch):
    rows = []
    for item in batch["files"]:
        data = store.read(batch["output_path"] + "/" + item["name"])
        rows.extend(pq.ParquetFile(pa.BufferReader(data)).read().to_pylist())
    return rows


@unittest.skipIf(pyspark is None, "Spark runtime is required")
class WeeklyRuntimeTests(unittest.TestCase):
    def test_week_move_late_arrival_and_replay_replace_the_entire_snapshot(self):
        with tempfile.TemporaryDirectory() as root:
            store = LocalStore(root)
            lake = SummaryLake(store, contract_version=2)
            reporter = Reporter("test_weekly", lambda _: None)
            old = deepcopy(events()[1])
            old["session"]["started_at"] = "2026-09-13T23:59:59+09:00"
            old["session"]["ended_at"] = "2026-09-14T00:20:00+09:00"
            lake.ingest(old)
            first = run_batch(store, contract_version=2, reporter=reporter)
            self.assertEqual(str(read_rows(store, first)[0]["week_start"]), "2026-09-07")
            corrected = deepcopy(old)
            corrected["revision"] = 2
            corrected["session"]["started_at"] = "2026-09-13T15:00:00Z"
            corrected["app_result"]["distanceMeters"] = 3900.5
            late = deepcopy(events()[2])
            late["session"]["started_at"] = "2026-08-31T00:00:00+09:00"
            late["session"]["ended_at"] = "2026-08-31T00:30:00+09:00"
            undated = events()[3]
            for event in (corrected, late, undated):
                lake.ingest(event)
            second = run_batch(store, contract_version=2, reporter=reporter)
            rows = {str(row["week_start"]): row for row in read_rows(store, second)}
            self.assertEqual(set(rows), {"2026-08-31", "2026-09-14", "None"})
            self.assertEqual(rows["2026-09-14"]["distance_m"], 3900.5)
            self.assertEqual(sum(row["final_observations"] for row in rows.values()), 3)
            self.assertNotEqual(first["job_key"], second["job_key"])
            self.assertEqual(second["first_week"], "2026-08-31")
            # Older redelivery neither changes input fingerprint nor creates another output.
            self.assertEqual(lake.ingest(old), "duplicate")
            replay = run_batch(LocalStore(root), contract_version=2, reporter=reporter)
            self.assertEqual(replay["status"], "reused")
            self.assertEqual(replay["output_manifest"], second["output_manifest"])
            self.assertEqual(len(store.list("weekly-commits")), 2)
            self.assertEqual(reporter.counts["committed"], 2)
            self.assertEqual(reporter.counts["reused"], 1)

    def test_empty_snapshot_is_explicit_and_reusable(self):
        with tempfile.TemporaryDirectory() as root:
            store = LocalStore(root)
            result = run_batch(store, contract_version=2, reporter=Reporter("test", lambda _: None))
            self.assertEqual(read_rows(store, result), [])
            self.assertEqual(result["rows"], 0)
            self.assertEqual(result["latest_sessions"], 0)
            self.assertIsNone(result["first_week"])
            self.assertEqual(run_batch(store, contract_version=2, reporter=Reporter("test", lambda _: None))["status"], "reused")

    def test_spark_output_without_manifest_recovers_after_publish_failure(self):
        with tempfile.TemporaryDirectory() as root:
            store = LocalStore(root)
            SummaryLake(store).ingest(events()[0])
            original = store.publish
            def fail(path, body):
                if path.startswith("weekly-commits/"):
                    raise OSError("Simulated commit publication outage")
                return original(path, body)
            store.publish = fail
            logs = []
            reporter = Reporter("test_weekly", logs.append)
            with self.assertRaises(OSError):
                run_batch(store, contract_version=2, reporter=reporter)
            self.assertEqual(store.list("weekly-commits"), [])
            self.assertEqual(reporter.counts["failed"], 1)
            self.assertIn('"stage": "publish"', logs[-1])
            recovered = run_batch(LocalStore(root), contract_version=2, reporter=reporter)
            self.assertEqual(recovered["status"], "committed")
            self.assertEqual(len(read_rows(store, recovered)), 1)
            self.assertEqual(len(store.list("weekly-commits")), 1)
