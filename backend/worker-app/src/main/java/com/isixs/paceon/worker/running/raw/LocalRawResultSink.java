package com.isixs.paceon.worker.running.raw;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** Immutable local DTO staging. Service PostgreSQL upsert replaces this port after Entity/DDL review. */
public final class LocalRawResultSink implements RawRunWorker.ResultSink {
    private final Path root;

    public LocalRawResultSink(Path root) throws IOException {
        Files.createDirectories(root);
        this.root = root.toRealPath();
    }

    @Override
    public void stage(RawRunBinding binding, JsonNode response) throws IOException {
        if (!"COMPLETED".equals(response.path("analysis_status").asText())
                || !response.path("result_row").isObject()) {
            throw new IllegalArgumentException("Only completed raw analysis can be staged");
        }
        String fingerprint = WorkerJson.text(response, "input_fingerprint");
        if (!fingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid raw input fingerprint");
        }
        String name = binding.runId() + "-" + binding.runSessionId() + "-r" + binding.inputRevision() + ".json";
        Path target = root.resolve(name);
        byte[] bytes = WorkerJson.write(response);
        Path temp = Files.createTempFile(root, "raw-result-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) { channel.write(buffer); }
                channel.force(true);
            }
            try {
                Files.createLink(target, temp);
            } catch (FileAlreadyExistsException exc) {
                if (!Arrays.equals(Files.readAllBytes(target), bytes)) {
                    throw new IllegalArgumentException("Different result for same run revision", exc);
                }
            }
            if (!Arrays.equals(Files.readAllBytes(target), bytes)) {
                throw new IOException("Raw result staging readback mismatch");
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
