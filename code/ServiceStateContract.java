package com.isixs.paceon.worker.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Validate the state consumed by the existing API and prescription calculator before committing it. */
final class ServiceStateContract {
    private ServiceStateContract() { }

    static void validate(JsonNode current, JsonNode fullState, JsonNode testStatus, int userId) {
        String initialization = testStatus.path("initialization_status").asText();
        if (current.isNull()) {
            require(fullState.isNull() && Set.of("NOT_STARTED", "IN_PROGRESS").contains(initialization), "initialization");
            return;
        }
        String owner = Integer.toString(userId);
        JsonNode state = current.path("state_json");
        require(current.isObject() && state.isObject() && owner.equals(current.path("user_id").asText())
                && owner.equals(state.path("user_id").asText()) && owner.equals(fullState.path("user_id").asText()), "owner");
        require("READY".equals(initialization)
                && initialization.equals(state.path("initialization_status").asText()), "initialization");
        Set<String> testRunIds = new HashSet<>();
        for (String key : List.of("r1", "r2", "r3")) {
            JsonNode test = testStatus.path("tests").path(key);
            JsonNode runId = test.path("run_id");
            require("COMPLETED".equals(test.path("status").asText())
                    && runId.isTextual() && !runId.asText().isBlank() && testRunIds.add(runId.asText()),
                    "tests." + key);
        }
        require(Set.of("beginner", "intermediate", "advanced").contains(state.path("tier").asText()), "tier");
        require(Set.of("low", "medium", "high").contains(state.path("confidence").asText()), "confidence");
        for (String field : List.of("vdot", "hrmax", "longest_30d_km", "weekly_km_prev", "weekly_km_cur")) {
            JsonNode number = state.path(field);
            boolean positive = field.equals("vdot") || field.equals("hrmax");
            require(number.isNumber() && Double.isFinite(number.doubleValue())
                    && (positive ? number.doubleValue() > 0 : number.doubleValue() >= 0), field);
        }
        require(state.path("hrmax").isIntegralNumber() && state.path("hrmax").canConvertToInt(), "hrmax");
        JsonNode zones = state.path("zones");
        require(zones.isArray() && zones.size() == 5, "zones");
        Set<String> seen = new HashSet<>();
        for (JsonNode zone : zones) {
            String code = zone.path("zone").asText();
            require(Set.of("Z1", "Z2", "Z3", "Z4", "Z5").contains(code) && seen.add(code), "zones.zone");
            require(zone.path("label").isTextual() && !zone.path("label").asText().isBlank(), "zones.label");
            JsonNode pace = zone.path("pace_sec_per_km");
            positivePair(pace, "zones.pace_sec_per_km");
            require(pace.get(0).asInt() >= pace.get(1).asInt(), "zones.pace_order");
            require(pace.equals(zone.path("pace_sec_km")), "zones.pace_alias");
            JsonNode heartRate = zone.path("hr_bpm");
            if (!heartRate.isNull()) {
                positivePair(heartRate, "zones.hr_bpm");
                require(heartRate.get(0).asInt() <= heartRate.get(1).asInt(), "zones.hr_order");
            }
        }
        dateOrNull(state.path("last_test_at"), "last_test_at");
        dateOrNull(state.path("next_test_due_at"), "next_test_due_at");
        require(state.path("next_test_due_at").equals(testStatus.path("retest_due_at")), "retest_due_at");
    }

    private static void positivePair(JsonNode pair, String field) {
        require(pair.isArray() && pair.size() == 2, field);
        for (JsonNode value : pair) {
            require(value.isIntegralNumber() && value.canConvertToInt() && value.intValue() > 0, field);
        }
    }

    private static void dateOrNull(JsonNode value, String field) {
        if (value.isNull()) return;
        require(value.isTextual(), field);
        try {
            require(LocalDate.parse(value.textValue()).toString().equals(value.textValue()), field);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Invalid public state field: " + field);
        }
    }

    private static void require(boolean valid, String field) {
        if (!valid) throw new IllegalArgumentException("Invalid public state field: " + field);
    }
}
