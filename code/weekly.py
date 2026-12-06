from zoneinfo import ZoneInfo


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
