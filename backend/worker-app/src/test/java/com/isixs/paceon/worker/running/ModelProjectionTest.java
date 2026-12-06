package com.isixs.paceon.worker.running;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class ModelProjectionTest {
    private JsonNode fixture() throws Exception {
        try (var input = getClass().getResourceAsStream("/model-result.json")) {
            return WorkerJson.read(input.readAllBytes());
        }
    }

    private PreparedModelResult prepared(JsonNode fixture, String runId, String configHash) {
        return new PreparedModelResult(runId, fixture.get("user_id").textValue(),
                fixture.get("input_revision").intValue(), fixture.get("generation").longValue(),
                fixture.get("input_sha256").textValue(), fixture.get("algo_version").textValue(),
                configHash, fixture.get("rows"));
    }

    @Test
    void preservesRealPythonModelRowsWithoutDatabaseWriteOrCompletionClaim() throws Exception {
        JsonNode fixture = fixture();
        PreparedModelResult result = prepared(fixture, fixture.get("run_id").textValue(), fixture.get("config_hash").textValue());
        PostgresDraft draft = PostgresDraft.fromModelResult(result);
        assertThat(draft.modelRows()).isEqualTo(fixture.get("rows"));
        assertThat(draft.analysisStatus()).isEqualTo("MODEL_OUTPUT_PREPARED");
        assertThat(draft.persistenceStatus()).isEqualTo("NOT_WRITTEN");
        assertThat(draft.modelRows().get("run_compliance").isEmpty()).isTrue();
        assertThat(draft.provenance()).containsEntry("input_revision", 2).containsEntry("generation", 1L);
        assertThat(draft.unresolved()).contains("user_lock_revision_generation_cas");
        assertThat(WorkerJson.write(draft)).isEqualTo(WorkerJson.write(PostgresDraft.fromModelResult(result)));
    }

    @Test
    void rejectsWrongModelIdentityOrConfiguration() throws Exception {
        JsonNode fixture = fixture();
        assertThatThrownBy(() -> prepared(fixture, "other-run", fixture.get("config_hash").textValue()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> prepared(fixture, fixture.get("run_id").textValue(), "0000000000000000"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cannotAttachFullModelResultToSummaryInput() throws Exception {
        JsonNode fixture = fixture();
        PreparedModelResult result = prepared(fixture, fixture.get("run_id").textValue(), fixture.get("config_hash").textValue());
        RunAnalysis analysis = new RunAnalysis(RunAnalysis.Status.MODEL_OUTPUT_PREPARED, java.util.List.of(), result);
        assertThatThrownBy(() -> PostgresDraft.from(new CommittedRunInput(null, null, null), analysis))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Summary input cannot");
    }
}
