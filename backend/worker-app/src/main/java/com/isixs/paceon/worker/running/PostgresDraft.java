package com.isixs.paceon.worker.running;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Future PostgreSQL mapping input; observations are not INSERT-ready service rows. */
public record PostgresDraft(Map<String, Object> provenance, String analysisStatus, List<String> reasons,
                            Map<String, Object> observations, JsonNode modelRows, JsonNode summaryReport,
                            String persistenceStatus, List<String> unresolved) {
    public static PostgresDraft from(CommittedRunInput input, RunAnalysis analysis) {
        if ((analysis.status() != RunAnalysis.Status.INPUT_UNSUPPORTED && analysis.status() != RunAnalysis.Status.SUMMARY_ONLY)
                || analysis.modelResult() != null) {
            throw new IllegalArgumentException("Summary input cannot authorize complete model output");
        }
        RunInputReference ref = input.reference();
        JsonNode app = input.payload().path("app_result");
        JsonNode session = input.payload().path("session");
        Map<String, Object> provenance = new LinkedHashMap<>();
        provenance.put("run_id", ref.runId());
        provenance.put("user_id", ref.userId());
        provenance.put("session_uuid", ref.sessionUuid());
        provenance.put("run_session_id", ref.runSessionId());
        provenance.put("summary_user_id", ref.summaryUserId());
        provenance.put("input_revision", ref.inputRevision());
        provenance.put("payload_sha256", input.payloadSha256());
        provenance.put("algo_version", null);
        provenance.put("config_hash", null);
        if (analysis.summaryResult() != null) {
            analysis.summaryResult().validateFor(input);
            provenance.put("summary_version", analysis.summaryResult().summaryVersion());
        }
        Map<String, Object> observations = new LinkedHashMap<>();
        observations.put("distance_m", app.get("distanceMeters").doubleValue());
        observations.put("active_duration_s", app.get("activeDurationSeconds").longValue());
        observations.put("avg_hr_bpm", nullableNumber(app.get("averageHeartRateBpm")));
        observations.put("avg_speed_mps", nullableNumber(app.get("averageSpeedMetersPerSecond")));
        Double pace = nullableNumber(app.get("averagePaceMillisPerKilometer"));
        observations.put("avg_pace_sec_per_km", pace == null ? null : pace / 1000);
        observations.put("started_at", nullableText(session.get("started_at")));
        observations.put("ended_at", nullableText(session.get("ended_at")));
        return new PostgresDraft(provenance, analysis.status().name(), analysis.reasons(), observations, null,
                analysis.summaryResult() == null ? null : analysis.summaryResult().report(),
                "NOT_WRITTEN", List.of("service_ddl_and_id_mapping", "distance_hr_integer_rounding",
                "moving_and_total_time_definition", "is_valid_policy", "max_hr_and_null_policy",
                "confirmed_at_policy", "user_lock_revision_generation_cas", "tombstone_and_consent_check",
                "atomic_result_state_and_report_ready_outbox"));
    }

    public static PostgresDraft fromModelResult(PreparedModelResult result) {
        return new PostgresDraft(Map.of("run_id", result.runId(), "user_id", result.userId(),
                "input_revision", result.inputRevision(), "generation", result.generation(),
                "input_sha256", result.inputSha256(), "algo_version", result.algoVersion(),
                "config_hash", result.configHash()), "MODEL_OUTPUT_PREPARED", List.of(), Map.of(), result.rows().deepCopy(), null,
                "NOT_WRITTEN", List.of("service_ddl_and_id_mapping", "user_lock_revision_generation_cas",
                "tombstone_and_consent_check", "atomic_result_state_and_report_ready_outbox"));
    }

    private static Double nullableNumber(JsonNode node) {
        return node.isNull() ? null : node.doubleValue();
    }

    private static String nullableText(JsonNode node) {
        return node.isNull() ? null : node.textValue();
    }
}
