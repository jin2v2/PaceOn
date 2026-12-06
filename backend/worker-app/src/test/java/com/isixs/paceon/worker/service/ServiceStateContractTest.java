package com.isixs.paceon.worker.service;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class ServiceStateContractTest {
    private ObjectNode current() {
        ObjectNode current = ServiceInputs.JSON.createObjectNode().put("user_id", "7");
        ObjectNode state = current.putObject("state_json").put("user_id", "7")
                .put("initialization_status", "READY").put("tier", "intermediate").put("confidence", "high")
                .put("vdot", 40.1).put("hrmax", 188).put("longest_30d_km", 4.52)
                .put("weekly_km_prev", 6.2).put("weekly_km_cur", 4.52)
                .put("last_test_at", "2026-09-07").put("next_test_due_at", "2026-10-05");
        var zones = state.putArray("zones");
        for (int i = 1; i <= 5; i++) {
            ObjectNode zone = zones.addObject().put("zone", "Z" + i).put("label", "Zone " + i);
            zone.putArray("pace_sec_km").add(400).add(350);
            zone.putArray("pace_sec_per_km").add(400).add(350);
            zone.putArray("hr_bpm").add(120).add(150);
        }
        return current;
    }

    private ObjectNode readyTests() {
        ObjectNode status = ServiceInputs.JSON.createObjectNode().put("initialization_status", "READY")
                .put("retest_due_at", "2026-10-05");
        ObjectNode tests = status.putObject("tests");
        for (String key : List.of("r1", "r2", "r3")) {
            tests.putObject(key).put("status", "COMPLETED").put("run_id", "run-" + key);
        }
        return status;
    }

    private void validate(ObjectNode current, ObjectNode testStatus) {
        ServiceStateContract.validate(current, ServiceInputs.JSON.createObjectNode().put("user_id", "7"),
                testStatus, 7);
    }

    private void validate(ObjectNode current) {
        validate(current, readyTests());
    }

    private void rejects(Consumer<ObjectNode> change) {
        ObjectNode current = current();
        change.accept((ObjectNode) current.path("state_json"));
        assertThatThrownBy(() -> validate(current)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void acceptsCompleteStateAndZeroHistory() {
        ObjectNode current = current();
        ObjectNode state = (ObjectNode) current.path("state_json");
        state.put("weekly_km_prev", 0).put("weekly_km_cur", 0).put("longest_30d_km", 0);
        ((ObjectNode) state.path("zones").get(0)).putNull("hr_bpm");
        assertThatCode(() -> validate(current)).doesNotThrowAnyException();
    }

    @Test void acceptsBeginnerAbilityAfterAllThreeInitialTests() {
        ObjectNode current = current();
        ObjectNode state = (ObjectNode) current.path("state_json");
        state.put("tier", "beginner");
        state.putArray("flags").add("easy20_not_continuous");
        assertThatCode(() -> validate(current)).doesNotThrowAnyException();
    }

    @Test void rejectsLegacyBeginnerReadyEvenWhenBothProjectionsAgree() {
        ObjectNode current = current();
        ((ObjectNode) current.path("state_json")).put("initialization_status", "BEGINNER_READY");
        ObjectNode tests = readyTests().put("initialization_status", "BEGINNER_READY");
        assertThatThrownBy(() -> validate(current, tests)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("initialization");
    }

    @Test void rejectsReadyWhenAnyInitialTestIsMissingOrIncomplete() {
        for (String key : List.of("r1", "r2", "r3")) {
            ObjectNode missing = readyTests();
            ((ObjectNode) missing.path("tests")).remove(key);
            assertThatThrownBy(() -> validate(current(), missing)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("tests." + key);
            for (String status : List.of("AVAILABLE", "LOCKED", "PROCESSING", "INVALID")) {
                ObjectNode incomplete = readyTests();
                ((ObjectNode) incomplete.path("tests").path(key)).put("status", status);
                assertThatThrownBy(() -> validate(current(), incomplete)).isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("tests." + key);
            }
        }
    }

    @Test void rejectsMissingOrReusedInitialTestRunIds() {
        for (String key : List.of("r1", "r2", "r3")) {
            ObjectNode missing = readyTests();
            ObjectNode test = (ObjectNode) missing.path("tests").path(key);
            test.remove("run_id");
            assertThatThrownBy(() -> validate(current(), missing)).isInstanceOf(IllegalArgumentException.class);
            test.putNull("run_id");
            assertThatThrownBy(() -> validate(current(), missing)).isInstanceOf(IllegalArgumentException.class);
            test.put("run_id", " ");
            assertThatThrownBy(() -> validate(current(), missing)).isInstanceOf(IllegalArgumentException.class);
        }
        ObjectNode repeated = readyTests();
        ((ObjectNode) repeated.path("tests").path("r2")).put("run_id", "run-r1");
        assertThatThrownBy(() -> validate(current(), repeated)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rejectsMissingPrescriptionInputsAndInvalidNumericTypes() {
        for (String key : List.of("vdot", "hrmax", "longest_30d_km", "weekly_km_prev", "weekly_km_cur", "confidence")) {
            rejects(state -> state.remove(key));
        }
        rejects(state -> state.put("vdot", "40.1"));
        rejects(state -> state.put("vdot", Double.NaN));
        rejects(state -> state.put("hrmax", 188.0));
        rejects(state -> state.put("hrmax", 0));
        rejects(state -> state.put("weekly_km_cur", -1));
    }

    @Test void rejectsForeignStateUnknownEnumsAndInconsistentInitialization() {
        rejects(state -> state.put("user_id", "8"));
        rejects(state -> state.put("tier", "TIER_2"));
        rejects(state -> state.put("confidence", "HIGH"));
        rejects(state -> state.put("initialization_status", "BEGINNER_READY"));
    }

    @Test void rejectsBrokenPublicZonesAndDateMismatch() {
        rejects(state -> ((ObjectNode) state.path("zones").get(1)).put("zone", "Z1"));
        rejects(state -> ((ObjectNode) state.path("zones").get(0)).remove("pace_sec_per_km"));
        rejects(state -> ((ObjectNode) state.path("zones").get(0)).putArray("pace_sec_per_km").add(350).add(400));
        rejects(state -> ((ObjectNode) state.path("zones").get(0)).putArray("hr_bpm").add(150).add(120));
        rejects(state -> state.put("last_test_at", "2026-02-30"));
        rejects(state -> state.remove("next_test_due_at"));
        rejects(state -> state.put("next_test_due_at", "2026-10-06"));
    }

    @Test void missingCurrentCannotClaimReadyOrCarryFullState() {
        var empty = ServiceInputs.JSON.nullNode();
        var waiting = ServiceInputs.JSON.createObjectNode().put("initialization_status", "IN_PROGRESS");
        assertThatCode(() -> ServiceStateContract.validate(empty, empty, waiting, 7)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ServiceStateContract.validate(empty, current(), waiting, 7))
                .isInstanceOf(IllegalArgumentException.class);
        waiting.put("initialization_status", "READY");
        assertThatThrownBy(() -> ServiceStateContract.validate(empty, empty, waiting, 7))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
