package com.isixs.paceon.worker.running;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** Provisional partial report, never a full model row set or runner-state update. */
public record SummaryModelResult(String runId, String userId, int inputRevision,
                                 String payloadSha256, String summaryVersion, JsonNode report) {
    public static final Map<String, String> UNAVAILABLE = Map.of(
            "compliance", "prescription_and_segment_distance_time_required",
            "hr_condition", "aligned_hr_speed_features_and_personal_baseline_required",
            "runner_state", "server_context_and_qualified_analysis_required");

    public SummaryModelResult { report = report.deepCopy(); }
    @Override public JsonNode report() { return report.deepCopy(); }
    public List<String> reasons() { return UNAVAILABLE.keySet().stream().sorted().map(UNAVAILABLE::get).toList(); }

    public void validateFor(CommittedRunInput input) {
        RunInputReference ref = input.reference();
        require(ref.runId().equals(runId) && ref.userId().equals(userId)
                && ref.inputRevision() == inputRevision && input.payloadSha256().equals(payloadSha256),
                "Model identity/revision/checksum mismatch");
        require("summary-v1".equals(summaryVersion), "Unsupported summary version");
        WorkerJson.fields(report, "distance_m", "active_duration_s", "reported_avg_hr_bpm",
                "reported_avg_speed_mps", "reported_avg_pace_sec_per_km",
                "pace_from_active_time_sec_per_km", "unavailable");
        JsonNode app = input.payload().path("app_result");
        sameNumber(report.get("distance_m"), app.get("distanceMeters"), 1);
        require(WorkerJson.integer(report, "active_duration_s", 0)
                == WorkerJson.integer(app, "activeDurationSeconds", 0), "Duration mismatch");
        sameNumber(report.get("reported_avg_hr_bpm"), app.get("averageHeartRateBpm"), 1);
        sameNumber(report.get("reported_avg_speed_mps"), app.get("averageSpeedMetersPerSecond"), 1);
        sameNumber(report.get("reported_avg_pace_sec_per_km"), app.get("averagePaceMillisPerKilometer"), 1000);
        double distance = app.path("distanceMeters").doubleValue();
        double duration = app.path("activeDurationSeconds").doubleValue();
        double speed = distance / duration * 60;
        double pace = 60000 / speed;
        JsonNode derived = report.get("pace_from_active_time_sec_per_km");
        if (distance <= 0 || duration <= 0 || !Double.isFinite(speed) || speed <= 0
                || !Double.isFinite(pace) || pace <= 0) {
            require(derived.isNull(), "Undefined pace must stay null");
        } else {
            require(derived.isNumber() && Double.isFinite(derived.doubleValue())
                    && Math.abs(derived.doubleValue() - pace) <= Math.abs(pace) * 1e-12,
                    "Invalid derived pace");
        }
        JsonNode unavailable = report.get("unavailable");
        WorkerJson.fields(unavailable, "compliance", "hr_condition", "runner_state");
        UNAVAILABLE.forEach((key, reason) -> require(reason.equals(WorkerJson.text(unavailable, key)),
                "Unavailable analysis cannot be completed"));
    }

    private static void sameNumber(JsonNode actual, JsonNode original, double divisor) {
        if (original.isNull()) { require(actual.isNull(), "Missing observation must stay null"); return; }
        require(actual.isNumber() && Double.isFinite(actual.doubleValue())
                && actual.doubleValue() == original.doubleValue() / divisor, "Observation mismatch");
    }

    private static void require(boolean condition, String message) {
        if (!condition) { throw new IllegalArgumentException(message); }
    }
}
