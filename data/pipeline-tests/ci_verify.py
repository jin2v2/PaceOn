"""Run all data-pipeline tests in CI and reject silently skipped Spark coverage."""

from __future__ import annotations

import json
import os
from pathlib import Path
import platform
import sys
import unittest


REQUIRED = {
    "test_spark.SparkTests.test_latest_revision_week_boundary_and_run_type",
    "test_spark.SparkTests.test_erd_run_results_are_deduplicated_and_weighted_for_api",
    "test_weekly_runtime.WeeklyRuntimeTests.test_week_move_late_arrival_and_replay_replace_the_entire_snapshot",
    "test_weekly_runtime.WeeklyRuntimeTests.test_spark_output_without_manifest_recovers_after_publish_failure",
    "test_recovery.RecoveryTests.test_failure_at_each_durable_boundary_then_restart",
    "test_recovery.RecoveryTests.test_crash_after_lake_commit_before_offset_commit_is_duplicate_on_restart",
    "test_recovery.RecoveryTests.test_broker_commit_failure_and_out_of_order_revision_recovery",
    "test_raw_run.RawLakeTest.test_end_can_arrive_first_then_become_ready",
    "test_raw_run.RawLakeTest.test_chunk_replay_is_idempotent_and_changed_body_conflicts",
    "test_raw_run.RawLakeTest.test_storage_failure_keeps_offset",
    "test_raw_run.RawContractTest.test_final_api_requires_nullable_sensor_keys_but_preserves_watch_state",
    "test_raw_run.RawContractTest.test_stream_end_maps_to_provisional_kafka_metadata",
    "test_raw_run.RawLakeTest.test_extra_sequence_is_terminal_even_when_expected_sequence_is_missing",
}


def cases(suite):
    for item in suite:
        if isinstance(item, unittest.TestSuite):
            yield from cases(item)
        else:
            yield item.id()


def main() -> int:
    root = Path(__file__).resolve().parent
    output = root / "output/ci-verification.json"
    output.parent.mkdir(parents=True, exist_ok=True)
    import pyspark

    system = platform.system()
    version = pyspark.__version__
    suite = unittest.defaultTestLoader.discover(str(root), pattern="test_*.py")
    missing = sorted(REQUIRED - set(cases(suite)))
    if missing:
        print("Required pipeline coverage is missing: " + ", ".join(missing), file=sys.stderr)
        return 1
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    summary = {
        "status": "passed" if result.wasSuccessful() and not result.skipped else "failed",
        "platform": system,
        "python": platform.python_version(),
        "pyspark": version,
        "tests_run": result.testsRun,
        "failures": len(result.failures),
        "errors": len(result.errors),
        "skipped": len(result.skipped),
        "required_cases": sorted(REQUIRED),
        "commit": os.getenv("CI_COMMIT_SHA"),
        "scope": "local Spark plus injected Kafka/HDFS client-boundary recovery",
    }
    output.write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(summary), flush=True)
    if os.getenv("PACEON_CI_REQUIRE_LINUX") == "1" and system != "Linux":
        print("This CI job must run on Linux", file=sys.stderr)
        return 1
    if version != "3.5.6":
        print("Unexpected PySpark version", file=sys.stderr)
        return 1
    return 0 if summary["status"] == "passed" else 1


if __name__ == "__main__":
    raise SystemExit(main())
