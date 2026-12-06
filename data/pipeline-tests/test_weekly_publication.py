from copy import deepcopy
from concurrent.futures import ThreadPoolExecutor
from contextlib import redirect_stdout
import io
import json
import tempfile
import unittest
from unittest.mock import patch
from uuid import uuid4

import pyarrow as pa
import pyarrow.parquet as pq

from app_samples import events
from paceon_contracts.summary import canonical, sha256
from paceon_hadoop.storage import LocalStore
from paceon_hadoop.summary_lake import SummaryLake
from paceon_spark.publication import plan_batch, publish_result, committed_result


class RangeTrackingStore(LocalStore):
    def __init__(self, root):
        super().__init__(root)
        self.parquet_full_reads = []
        self.range_lengths = []

    def read(self, path):
        if path.endswith(".parquet"):
            self.parquet_full_reads.append(path)
            raise AssertionError("Publication must not load a full Parquet file")
        return super().read(path)

    def read_range(self, path, offset, length):
        self.range_lengths.append(length)
        return super().read_range(path, offset, length)


class PublicationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.store = LocalStore(self.temp.name)
        lake = SummaryLake(self.store)
        for event in events():
            lake.ingest(event)
        self.entries, self.fingerprint = lake.snapshot()
        self.plan = plan_batch(self.entries, self.fingerprint, "Asia/Seoul", 2)

    def output(self, plan=None):
        plan = plan or self.plan
        path = f"weekly/{plan['job_key']}/{uuid4().hex}"
        buffer = pa.BufferOutputStream()
        pq.write_table(pa.table({"distance_m": [3020.0]}), buffer)
        self.store.publish(path + "/part-000.parquet", buffer.getvalue().to_pybytes())
        self.store.publish(path + "/_SUCCESS", b"")
        return path

    def test_plan_key_covers_timezone_version_and_latest_week_scope(self):
        self.assertEqual(self.plan["input_revisions"], 4)
        self.assertEqual(self.plan["latest_sessions"], 3)
        self.assertEqual(self.plan["undated_sessions"], 1)
        self.assertEqual(self.plan["first_week"], "2026-09-07")
        reversed_plan = plan_batch(list(reversed(self.entries)), self.fingerprint, "Asia/Seoul", 2)
        self.assertEqual(reversed_plan, self.plan)
        self.assertNotEqual(self.plan["job_key"], plan_batch(self.entries, self.fingerprint, "UTC", 2)["job_key"])
        with self.assertRaises(ValueError):
            plan_batch(self.entries, self.fingerprint, "Asia/Seoul", 1)

    def test_concurrent_attempts_choose_one_commit_and_ignore_orphans(self):
        first, second = self.output(), self.output()
        self.assertIsNone(committed_result(self.store, self.plan))
        with ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(lambda path: publish_result(self.store, self.plan, path), (first, second)))
        winner = next(result for result in results if result["status"] == "committed")
        loser = next(result for result in results if result["status"] == "reused")
        self.assertEqual(winner["status"], "committed")
        self.assertEqual(loser["status"], "reused")
        self.assertEqual(loser["output_path"], winner["output_path"])
        self.assertEqual(self.store.list("weekly-commits"), [self.plan["job_key"] + ".json"])

    def test_restart_after_commit_success_but_lost_response(self):
        original = self.store.publish
        def lost_response(path, data):
            result = original(path, data)
            if path.startswith("weekly-commits/"):
                raise OSError("Lost successful response")
            return result
        output = self.output()
        self.store.publish = lost_response
        with self.assertRaises(OSError):
            publish_result(self.store, self.plan, output)
        result = committed_result(LocalStore(self.temp.name), self.plan)
        self.assertEqual(result["output_path"], output)

    def test_output_corruption_is_not_silently_reused_or_overwritten(self):
        output = self.output()
        publish_result(self.store, self.plan, output)
        (self.store.root / output / "part-000.parquet").write_bytes(b"corrupt")
        with self.assertRaises(Exception):
            committed_result(self.store, self.plan)
        self.assertEqual(len(self.store.list("weekly-commits")), 1)

    def test_publish_and_reuse_validate_without_full_parquet_download(self):
        output = self.output()
        tracking = RangeTrackingStore(self.temp.name)
        result = publish_result(tracking, self.plan, output)
        self.assertEqual(result["rows"], 1)
        self.assertEqual(committed_result(tracking, self.plan)["rows"], 1)
        self.assertEqual(tracking.parquet_full_reads, [])
        self.assertGreater(len(tracking.range_lengths), 0)

    def test_large_parquet_uses_bounded_footer_ranges(self):
        output = f"weekly/{self.plan['job_key']}/{uuid4().hex}"
        target = self.store._path(output + "/part-large.parquet")
        target.parent.mkdir(parents=True, exist_ok=True)
        table = pa.table({"value": pa.array(range(500_000), type=pa.int64())})
        pq.write_table(table, target, compression=None)
        self.store.publish(output + "/_SUCCESS", b"")
        tracking = RangeTrackingStore(self.temp.name)
        result = publish_result(tracking, self.plan, output)
        self.assertEqual(result["rows"], 500_000)
        self.assertEqual(tracking.parquet_full_reads, [])
        self.assertLess(max(tracking.range_lengths), target.stat().st_size // 10)

    def test_missing_success_never_publishes_and_foreign_path_is_rejected(self):
        output = self.output()
        (self.store.root / output / "_SUCCESS").unlink()
        with self.assertRaises(FileNotFoundError):
            publish_result(self.store, self.plan, output)
        self.assertEqual(self.store.list("weekly-commits"), [])
        with self.assertRaises(ValueError):
            publish_result(self.store, self.plan, "weekly/other/result")

    def test_scope_handles_week_move_and_null_date_without_arrival_date(self):
        old = deepcopy(self.entries[0][0])
        old["session"]["started_at"] = "2026-09-13T23:59:59+09:00"
        new = deepcopy(old)
        new["revision"] += 1
        new["session"]["started_at"] = "2026-09-13T15:00:00Z"
        pairs = [(e, {"session_uuid": e["session"]["session_uuid"], "revision": e["revision"]}) for e in (old, new)]
        plan = plan_batch(pairs, sha256(canonical([old, new])), "Asia/Seoul", 2)
        self.assertEqual((plan["first_week"], plan["last_week"]), ("2026-09-14", "2026-09-14"))
        new["session"]["started_at"] = None
        plan = plan_batch(pairs, "fixture", "Asia/Seoul", 2)
        self.assertIsNone(plan["first_week"])
        self.assertEqual(plan["undated_sessions"], 1)

    def test_plan_and_status_commands_do_not_publish_or_start_spark(self):
        from paceon_spark.weekly import main
        def inspect(option):
            out = io.StringIO()
            with patch("paceon_spark.weekly.make_store", return_value=self.store), \
                    patch("sys.argv", ["paceon-weekly", "--contract-version", "2", option]), redirect_stdout(out):
                main()
            return json.loads(out.getvalue())
        self.assertEqual(inspect("--plan-only"), self.plan)
        self.assertEqual(inspect("--status")["status"], "pending")
        self.assertEqual(self.store.list("weekly-commits"), [])
        publish_result(self.store, self.plan, self.output())
        self.assertEqual(inspect("--status")["status"], "current")
        self.assertEqual(len(self.store.list("weekly-commits")), 1)
