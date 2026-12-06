package com.isixs.paceon.worker.running.raw;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.WorkerJson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalRawResultSinkTest {
    @TempDir Path temporary;

    @Test void sameRevisionIsIdempotentAndDifferentFingerprintConflicts() throws Exception {
        var binding = new RawRunBinding("11111111-1111-4111-8111-111111111111", 7, 42, 1,
                "2026-09-15T00:10:00Z", List.of(), null);
        var sink = new LocalRawResultSink(temporary);
        JsonNode original = WorkerJson.read(("{\"analysis_status\":\"COMPLETED\",\"result_row\":{},"
                + "\"input_fingerprint\":\"" + "a".repeat(64) + "\"}").getBytes());
        JsonNode conflict = WorkerJson.read(("{\"analysis_status\":\"COMPLETED\",\"result_row\":{},"
                + "\"input_fingerprint\":\"" + "b".repeat(64) + "\"}").getBytes());
        sink.stage(binding, original);
        sink.stage(binding, original);
        assertThatThrownBy(() -> sink.stage(binding, conflict))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("same run revision");
        try (var files = Files.list(temporary)) {
            assertThat(files.toList()).hasSize(1);
        }
    }
}
