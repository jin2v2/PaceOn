"""User/week/run-type aggregates from a fixed set of committed summary revisions."""

import argparse
import json
import os
import time
from uuid import uuid4
from zoneinfo import ZoneInfo

from paceon_hadoop.summary_lake import SummaryLake
from paceon_hadoop.storage import LocalStore
from paceon_kafka.summary import make_store
from paceon_observability import Reporter
from .publication import plan_batch, committed_result, publish_result


def require_utc(frame, timezone):
    ZoneInfo(timezone)
    if frame.sparkSession.conf.get("spark.sql.session.timeZone") != "UTC":
        raise ValueError("Weekly aggregation requires Spark session timezone UTC")


def aggregate_weekly(frame, timezone="Asia/Seoul"):
    from pyspark.sql import Window, functions as F
    require_utc(frame, timezone)
    # Select latest revision BEFORE assigning weeks. A correction can move weeks.
    latest = frame.withColumn("_rank", F.row_number().over(
        Window.partitionBy("session_uuid").orderBy(F.col("revision").desc())))
    latest = latest.where(F.col("_rank") == 1)
    local_start = F.from_utc_timestamp(F.to_timestamp("started_at"), timezone)
    latest = latest.withColumn("week_start", F.to_date(F.date_trunc("week", local_start)))
    # is_valid is recommendation eligibility in the ERD, not permission to erase
    # a completed run from history. Count it separately, retain completed totals.
    return latest.groupBy("user_id", "week_start", "run_type").agg(
        F.count("*").alias("sessions"),
        F.sum(F.col("is_valid").cast("long")).alias("valid_sessions"),
        F.sum("distance_m").alias("distance_m"),
        F.sum("moving_time_s").alias("moving_time_s"),
        F.sum("total_time_s").alias("total_time_s"),
    )


def aggregate_app_weekly(frame, timezone="Asia/Seoul"):
    """Final observations; missing authoritative start dates remain undated."""
    from pyspark.sql import Window, functions as F
    require_utc(frame, timezone)
    latest = frame.withColumn("_rank", F.row_number().over(
        Window.partitionBy("session_uuid").orderBy(F.col("revision").desc())))
    latest = latest.where(F.col("_rank") == 1)
    local_start = F.from_utc_timestamp(F.to_timestamp("started_at"), timezone)
    latest = latest.withColumn("week_start", F.to_date(F.date_trunc("week", local_start)))
    # Null week_start is an undated bucket, never a guessed upload-date week.
    return latest.groupBy("user_id", "week_start", "run_type").agg(
        F.count("*").alias("final_observations"),
        F.sum("distance_m").alias("distance_m"),
        F.sum("active_duration_s").alias("active_duration_s"),
    )


def aggregate_run_results_weekly(frame, timezone="Asia/Seoul"):
    """Aggregate the ERD run_sessions + run_results projection for the report API.

    The input is a joined, append-friendly snapshot.  If repeated analysis rows
    are supplied, the latest ``processed_at`` wins per internal run_session_id.
    Pace is derived from total duration and distance, never averaged from per-run
    pace values.
    """
    from pyspark.sql import Window, functions as F
    require_utc(frame, timezone)
    required = {"run_session_id", "user_id", "started_at", "distance_m", "duration_s", "processed_at"}
    missing = required - set(frame.columns)
    if missing:
        raise ValueError(f"Missing run result columns: {sorted(missing)}")
    ready = frame.where(F.col("report_status") == "READY") if "report_status" in frame.columns else frame
    latest = ready.withColumn(
        "_rank",
        F.row_number().over(
            Window.partitionBy("run_session_id").orderBy(F.to_timestamp("processed_at").desc())
        ),
    ).where(F.col("_rank") == 1)
    local_start = F.from_utc_timestamp(F.to_timestamp("started_at"), timezone)
    latest = latest.withColumn("week_start", F.to_date(F.date_trunc("week", local_start)))
    totals = latest.groupBy("user_id", "week_start").agg(
        F.count("*").alias("run_count"),
        F.round(F.sum("distance_m"), 1).alias("distance_m"),
        F.sum("duration_s").cast("long").alias("duration_s"),
    )
    return (
        totals.withColumn("week_end", F.date_add("week_start", 6))
        .withColumn(
            "avg_pace_sec_per_km",
            F.when(F.col("distance_m") > 0, F.round(F.col("duration_s") * 1000 / F.col("distance_m")).cast("long")),
        )
        .select("user_id", "week_start", "week_end", "run_count", "distance_m", "duration_s", "avg_pace_sec_per_km")
    )


def run_batch(store, hdfs_uri="hdfs://namenode:9000", master="local[2]", timezone="Asia/Seoul", contract_version=1,
              reporter=None):
    from pyspark.sql import SparkSession
    from pyspark.sql.types import StructType
    reporter = reporter or Reporter("spark_weekly")
    started = time.monotonic()
    spark = None
    plan = None
    stage = "snapshot"
    reporter.emit("started", timezone=timezone, contract_version=contract_version, spark_master=master)
    try:
        entries, fingerprint = SummaryLake(store).snapshot()
        plan = plan_batch(entries, fingerprint, timezone, contract_version)
        reporter.emit("snapshot_ready", **{k: v for k, v in plan.items() if k != "input_manifest_paths"})
        stage = "read_previous"
        previous = committed_result(store, plan)
        if previous is not None:
            reporter.emit("reused", job_key=plan["job_key"], rows=previous["rows"],
                          elapsed_ms=round((time.monotonic() - started) * 1000))
            return {**previous, "status": "reused"}
        stage = "spark"
        spark = (SparkSession.builder.master(master).appName("paceon-summary-weekly")
                 .config("spark.sql.session.timeZone", "UTC")
                 .config("spark.sql.shuffle.partitions", "2")
                 .config("spark.hadoop.dfs.client.use.datanode.hostname", "true")
                 .config("spark.hadoop.fs.defaultFS", "file:///" if isinstance(store, LocalStore) else hdfs_uri)
                 .config("spark.ui.enabled", "false").getOrCreate())
        spark.sparkContext.setLogLevel("WARN")
        root = store.root.as_uri() if isinstance(store, LocalStore) else hdfs_uri.rstrip("/") + store.root
        if entries:
            paths = [root + "/" + manifest["parquet_path"] for _, manifest in entries]
            frame = spark.read.parquet(*paths)
        else:
            schema = (StructType().add("session_uuid", "string").add("revision", "integer")
                      .add("user_id", "integer").add("run_type", "string").add("started_at", "string"))
            if contract_version == 1:
                schema = (schema.add("is_valid", "boolean").add("distance_m", "long")
                          .add("moving_time_s", "long").add("total_time_s", "long"))
            else:
                schema = schema.add("distance_m", "double").add("active_duration_s", "long")
            frame = spark.createDataFrame([], schema)
        aggregate = aggregate_weekly if contract_version == 1 else aggregate_app_weekly
        result = aggregate(frame, timezone)
        output = f"weekly/{plan['job_key']}/{uuid4().hex}"
        result.write.mode("errorifexists").parquet(root + "/" + output)
        stage = "publish"
        # Read actual persisted bytes with PyArrow and bind their checksums to the commit.
        published = publish_result(store, plan, output)
        reporter.emit(published["status"], job_key=plan["job_key"], rows=published["rows"],
                      output_manifest=published["output_manifest"],
                      elapsed_ms=round((time.monotonic() - started) * 1000))
        return published
    except Exception as exc:
        reporter.emit("failed", stage=stage, job_key=plan["job_key"] if plan else None,
                      error_type=type(exc).__name__, elapsed_ms=round((time.monotonic() - started) * 1000))
        raise
    finally:
        if spark is not None:
            spark.stop()


def main():
    parser = argparse.ArgumentParser(description="Recompute summary weekly snapshot; no backend DB writes")
    parser.add_argument("--master", default=os.getenv("SPARK_MASTER", "local[2]"))
    parser.add_argument("--hdfs-uri", default=os.getenv("HDFS_URI", "hdfs://namenode:9000"))
    parser.add_argument("--timezone", default="Asia/Seoul")
    parser.add_argument("--contract-version", type=int, choices=[1, 2], default=int(os.getenv("SUMMARY_VERSION", "1")))
    inspection = parser.add_mutually_exclusive_group()
    inspection.add_argument("--plan-only", action="store_true", help="Validate and describe input snapshot without Spark/output writes")
    inspection.add_argument("--status", action="store_true", help="Check whether this exact snapshot has a verified output")
    args = parser.parse_args()
    store = make_store()
    if args.plan_only or args.status:
        entries, fingerprint = SummaryLake(store).snapshot()
        plan = plan_batch(entries, fingerprint, args.timezone, args.contract_version)
        result = plan
        if args.status:
            committed = committed_result(store, plan)
            result = {**(committed or plan), "status": "current" if committed else "pending"}
        print(json.dumps(result, ensure_ascii=False))
        return
    print(json.dumps(run_batch(store, args.hdfs_uri, args.master, args.timezone, args.contract_version), ensure_ascii=False))


if __name__ == "__main__":
    main()
