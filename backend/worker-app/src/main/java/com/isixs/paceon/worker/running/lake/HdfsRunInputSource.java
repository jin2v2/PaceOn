package com.isixs.paceon.worker.running.lake;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.CommittedRunInput;
import com.isixs.paceon.worker.running.RunInputReference;
import com.isixs.paceon.worker.running.RunInputSource;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Direct Java reader for the existing Python SummaryLake v2 layout. */
public final class HdfsRunInputSource implements RunInputSource {
    private final LakeStore store;

    public HdfsRunInputSource(LakeStore store) { this.store = store; }

    @Override
    public Optional<CommittedRunInput> load(RunInputReference ref) throws IOException {
        Optional<byte[]> commit = store.read(ref.commitPath());
        if (commit.isEmpty()) { return Optional.empty(); }
        JsonNode manifest = WorkerJson.read(commit.get());
        check(WorkerJson.integer(manifest, "version", 1) == 2, "Expected v2 manifest");
        check(ref.sessionUuid().equals(WorkerJson.text(manifest, "session_uuid")), "Manifest UUID mismatch");
        check(ref.inputRevision() == WorkerJson.integer(manifest, "revision", 1), "Manifest revision mismatch");
        String hash = WorkerJson.text(manifest, "payload_sha256");
        check(hash.matches("[0-9a-f]{64}"), "Invalid payload checksum");
        String path = "objects/%s/r%d-%s.parquet".formatted(ref.sessionUuid(), ref.inputRevision(), hash);
        check(path.equals(WorkerJson.text(manifest, "parquet_path")), "Manifest object path mismatch");
        Optional<byte[]> bytes = store.read(path);
        if (bytes.isEmpty()) { return Optional.empty(); }
        check(WorkerJson.sha256(bytes.get()).equals(WorkerJson.text(manifest, "parquet_sha256")),
                "Parquet checksum mismatch");
        Map<String, Object> row = SummaryParquetReader.read(bytes.get());
        check(row.get("payload_json") instanceof String, "Missing payload_json");
        byte[] payloadBytes = ((String) row.get("payload_json")).getBytes(StandardCharsets.UTF_8);
        check(payloadBytes.length <= 900_000 && WorkerJson.sha256(payloadBytes).equals(hash), "Payload checksum mismatch");
        JsonNode payload = WorkerJson.read(payloadBytes);
        validatePayload(payload, ref);
        validateProjection(row, payload, ref);
        JsonNode session = payload.get("session");
        JsonNode expectedOwner = WorkerJson.read(WorkerJson.write(Map.of("session_uuid", ref.sessionUuid(),
                "id", ref.runSessionId(), "user_id", ref.summaryUserId(),
                "client_session_id", WorkerJson.text(session, "client_session_id"))));
        for (String ownerPath : new String[]{"owners/uuid-" + ref.sessionUuid() + ".json",
                "owners/id-" + ref.runSessionId() + ".json"}) {
            Optional<byte[]> owner = store.read(ownerPath);
            if (owner.isEmpty()) { return Optional.empty(); }
            check(expectedOwner.equals(WorkerJson.read(owner.get())), "Committed owner mismatch");
        }
        return Optional.of(new CommittedRunInput(ref, payload, hash, (String) row.get("payload_json")));
    }

    private static void validatePayload(JsonNode payload, RunInputReference ref) {
        WorkerJson.fields(payload, "schema_version", "event_id", "revision", "emitted_at", "session", "app_result");
        check(WorkerJson.integer(payload, "schema_version", 1) == 2, "Expected v2 payload");
        check(WorkerJson.integer(payload, "revision", 1) == ref.inputRevision(), "Payload revision mismatch");
        String eventId = WorkerJson.text(payload, "event_id");
        check(UUID.fromString(eventId).toString().equals(eventId), "Invalid event UUID");
        OffsetDateTime.parse(WorkerJson.text(payload, "emitted_at"));
        JsonNode session = payload.path("session");
        WorkerJson.fields(session, "id", "session_uuid", "user_id", "client_session_id", "run_type", "status",
                "started_at", "ended_at");
        check(WorkerJson.integer(session, "id", 1) == ref.runSessionId(), "Internal ID mismatch");
        check(WorkerJson.integer(session, "user_id", 1) == ref.summaryUserId(), "User mismatch");
        check(WorkerJson.text(session, "session_uuid").equals(ref.sessionUuid()), "Session UUID mismatch");
        check(Set.of("TARGET", "TEST").contains(WorkerJson.text(session, "run_type")), "Unknown run type");
        check(Set.of("ENDED", "PROCESSING", "COMPLETED").contains(WorkerJson.text(session, "status")), "Unknown run status");
        OffsetDateTime start = instant(session.get("started_at"));
        OffsetDateTime end = instant(session.get("ended_at"));
        check(start == null || end == null || !end.isBefore(start), "Session ends before start");
        JsonNode app = payload.path("app_result");
        WorkerJson.fields(app, "sessionId", "sequence", "measuredAtEpochMs", "distanceMeters", "averageHeartRateBpm",
                "averageSpeedMetersPerSecond", "averagePaceMillisPerKilometer", "activeDurationSeconds", "isFinal");
        check(WorkerJson.text(app, "sessionId").equals(WorkerJson.text(session, "client_session_id")), "Client ID mismatch");
        check(app.get("sessionId").textValue().length() <= 256, "Client ID too long");
        for (String field : new String[]{"sequence", "measuredAtEpochMs", "activeDurationSeconds"}) {
            WorkerJson.integer(app, field, 0);
        }
        check(app.get("measuredAtEpochMs").longValue() <= 253402300799999L, "Measured time out of range");
        check(app.get("isFinal").isBoolean() && app.get("isFinal").booleanValue(), "Nonfinal upload");
        number(app.get("distanceMeters"), false, false);
        number(app.get("averageHeartRateBpm"), true, true);
        number(app.get("averageSpeedMetersPerSecond"), true, false);
        number(app.get("averagePaceMillisPerKilometer"), true, false);
    }

    private static void validateProjection(Map<String, Object> row, JsonNode payload, RunInputReference ref) {
        check(row.keySet().equals(Set.of("session_uuid", "run_session_id", "user_id", "revision", "run_type",
                "started_at", "distance_m", "active_duration_s", "avg_pace_sec_per_km", "avg_speed_mps", "avg_hr_bpm",
                "payload_json")), "Unexpected Parquet columns");
        JsonNode app = payload.get("app_result");
        check(ref.sessionUuid().equals(row.get("session_uuid")), "Projected UUID mismatch");
        equalNumber(row.get("run_session_id"), ref.runSessionId());
        equalNumber(row.get("user_id"), ref.summaryUserId());
        equalNumber(row.get("revision"), ref.inputRevision());
        check(payload.get("session").get("run_type").textValue().equals(row.get("run_type")), "Projected run type mismatch");
        OffsetDateTime start = instant(payload.get("session").get("started_at"));
        check(Objects.equals(start == null ? null : start.toInstant(),
                row.get("started_at") == null ? null : OffsetDateTime.parse((String) row.get("started_at")).toInstant()),
                "Projected start mismatch");
        equalNumber(row.get("distance_m"), app.get("distanceMeters").numberValue());
        equalNumber(row.get("active_duration_s"), app.get("activeDurationSeconds").numberValue());
        equalNumber(row.get("avg_hr_bpm"), app.get("averageHeartRateBpm").numberValue());
        equalNumber(row.get("avg_speed_mps"), app.get("averageSpeedMetersPerSecond").numberValue());
        JsonNode pace = app.get("averagePaceMillisPerKilometer");
        equalNumber(row.get("avg_pace_sec_per_km"), pace.isNull() ? null : pace.doubleValue() / 1000);
    }

    private static OffsetDateTime instant(JsonNode value) {
        if (value.isNull()) { return null; }
        check(value.isTextual(), "Expected offset timestamp or null");
        return OffsetDateTime.parse(value.textValue());
    }

    private static void number(JsonNode value, boolean nullable, boolean positive) {
        if (nullable && value.isNull()) { return; }
        check(value.isNumber() && Double.isFinite(value.doubleValue())
                && (positive ? value.doubleValue() > 0 : value.doubleValue() >= 0), "Invalid summary number");
    }

    private static void equalNumber(Object actual, Number expected) {
        if (expected == null) { check(actual == null, "Projected null mismatch"); return; }
        check(actual instanceof Number && new java.math.BigDecimal(actual.toString())
                .compareTo(new java.math.BigDecimal(expected.toString())) == 0, "Projected number mismatch");
    }

    private static void check(boolean condition, String reason) {
        if (!condition) { throw new IllegalArgumentException(reason); }
    }
}
