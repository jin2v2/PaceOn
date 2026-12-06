import unittest

from paceon_contracts.summary import flat_row
from paceon_spark.weekly import aggregate_weekly
from samples import EXPECTED, fixtures

try:
    from pyspark.sql import SparkSession
except ImportError:
    SparkSession = None


@unittest.skipIf(SparkSession is None, "Spark runtime is required")
class SparkTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.spark = (SparkSession.builder.master("local[2]").appName("summary-tests")
                     .config("spark.sql.session.timeZone", "UTC")
                     .config("spark.sql.shuffle.partitions", "2")
                     .config("spark.ui.enabled", "false").getOrCreate())
        cls.spark.sparkContext.setLogLevel("ERROR")

    @classmethod
    def tearDownClass(cls):
        cls.spark.stop()

    def test_latest_revision_week_boundary_and_run_type(self):
        frame = self.spark.createDataFrame([flat_row(e) for e in fixtures()])
        rows = aggregate_weekly(frame).orderBy("user_id", "week_start", "run_type").collect()
        actual = [{**row.asDict(), "week_start": str(row.week_start)} for row in rows]
        self.assertEqual(actual, EXPECTED)

    def test_empty_input_does_not_resurrect_previous_results(self):
        frame = self.spark.createDataFrame([flat_row(fixtures()[0])]).limit(0)
        self.assertEqual(aggregate_weekly(frame).count(), 0)

    def test_explicit_timezone_monday_midnight_year_boundary_and_utc_guard(self):
        from paceon_spark.weekly import aggregate_app_weekly
        frame = self.spark.createDataFrame([
            {"session_uuid": str(index), "revision": 1, "user_id": 7, "run_type": "TARGET",
             "started_at": start, "distance_m": 1000.0, "active_duration_s": 300}
            for index, start in enumerate(("2027-01-04T04:59:59Z", "2027-01-04T05:00:00Z"))])
        rows = aggregate_app_weekly(frame, "America/New_York").collect()
        self.assertEqual({str(row.week_start) for row in rows}, {"2026-12-28", "2027-01-04"})
        self.assertTrue(all(row.final_observations == 1 for row in rows))
        self.spark.conf.set("spark.sql.session.timeZone", "Asia/Seoul")
        try:
            with self.assertRaises(ValueError):
                aggregate_app_weekly(frame)
        finally:
            self.spark.conf.set("spark.sql.session.timeZone", "UTC")

    def test_app_revisions_null_dates_and_active_time(self):
        from app_samples import events, EXPECTED as APP_EXPECTED
        from paceon_spark.weekly import aggregate_app_weekly
        from pyspark.sql.types import StructType
        schema = (StructType().add("session_uuid", "string").add("revision", "integer")
                  .add("user_id", "integer").add("run_type", "string").add("started_at", "string")
                  .add("distance_m", "double").add("active_duration_s", "long"))
        frame = self.spark.createDataFrame([flat_row(e) for e in events()], schema)
        rows = aggregate_app_weekly(frame).orderBy("user_id", "week_start", "run_type").collect()
        actual = [{**row.asDict(), "week_start": str(row.week_start) if row.week_start else None} for row in rows]
        self.assertEqual(actual, APP_EXPECTED)
        self.assertEqual(aggregate_app_weekly(frame.limit(0)).count(), 0)

    def test_erd_run_results_are_deduplicated_and_weighted_for_api(self):
        from paceon_spark.weekly import aggregate_run_results_weekly
        # SQL literals keep this aggregation test inside the JVM. This also runs
        # on Windows hosts where PySpark cannot spawn its Python worker.
        frame = self.spark.sql("""
            SELECT * FROM VALUES
              (1, 7, '2026-09-14T15:00:00Z', 1000.0D, 300, '2026-09-14T15:10:00Z', 'READY'),
              (1, 7, '2026-09-14T15:00:00Z', 1200.0D, 360, '2026-09-14T15:11:00Z', 'READY'),
              (2, 7, '2026-09-20T14:59:59Z',  800.0D, 320, '2026-09-20T15:10:00Z', 'READY'),
              (3, 7, '2026-09-20T15:00:00Z',  900.0D, 450, '2026-09-20T15:10:00Z', 'PROCESSING')
            AS runs(run_session_id, user_id, started_at, distance_m, duration_s, processed_at, report_status)
        """)
        actual = aggregate_run_results_weekly(frame).collect()
        self.assertEqual(len(actual), 1)
        result = actual[0].asDict()
        self.assertEqual(str(result["week_start"]), "2026-09-14")
        self.assertEqual(str(result["week_end"]), "2026-09-20")
        self.assertEqual((result["run_count"], result["distance_m"], result["duration_s"]), (2, 2000.0, 680))
        self.assertEqual(result["avg_pace_sec_per_km"], 340)
