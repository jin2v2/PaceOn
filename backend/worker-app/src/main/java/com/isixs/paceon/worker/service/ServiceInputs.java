package com.isixs.paceon.worker.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.isixs.paceon.worker.running.WorkerJson;
import com.isixs.paceon.worker.running.raw.HdfsRawRunInputSource;
import com.isixs.paceon.worker.running.raw.RawRunBinding;
import com.isixs.paceon.worker.running.raw.RawRunEndedEvent;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.sql.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Reads the existing service contract. It never imports api-app or changes its entities. */
public final class ServiceInputs {
    static final ObjectMapper JSON = new ObjectMapper();
    static final int MAX_BYTES = 32_000_000;
    private final int timezone;
    private final String modelRevision;
    private final HdfsRawRunInputSource archive;

    public ServiceInputs(int timezone, String modelRevision, HdfsRawRunInputSource archive) {
        if (timezone < -720 || timezone > 840 || modelRevision == null || modelRevision.isBlank()) {
            throw new IllegalArgumentException("Explicit time zone and model revision required");
        }
        this.timezone = timezone;
        this.modelRevision = modelRevision;
        this.archive = archive;
    }

    record Chunk(String id, long from, long to, String hash, byte[] body) { }
    public record Snapshot(int userId, ObjectNode request, String fingerprint,
                           Map<Long, List<Chunk>> chunks, Map<Long, String> endedAt) { }

    public Snapshot read(Connection connection, int userId, boolean lock, boolean bodies) throws SQLException, IOException {
        ObjectNode source = JSON.createObjectNode();
        ObjectNode request = JSON.createObjectNode().put("protocol_version", 3).put("user_id", userId);
        source.put("model_revision", modelRevision);
        Integer birthYear;
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT birth_year,height_cm,weight_kg,profile_completed,consent_granted,is_active,created_at,consent_updated_at
                FROM public.users WHERE id=?
                """ + (lock ? " FOR UPDATE" : ""))) {
            statement.setInt(1, userId);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next() || !row.getBoolean("is_active") || !row.getBoolean("consent_granted")) {
                    throw new InputUnavailable("CONSENT_OR_USER_UNAVAILABLE");
                }
                birthYear = (Integer) row.getObject("birth_year", Integer.class);
                ObjectNode profile = source.putObject("profile");
                profile.put("user_id", Integer.toString(userId));
                profile.put("height_cm", row.getBigDecimal("height_cm"));
                profile.put("weight_kg", row.getBigDecimal("weight_kg"));
                profile.put("created_at", row.getTimestamp("created_at").toInstant().atOffset(ZoneOffset.UTC).toLocalDate().toString());
                source.put("profile_completed", row.getBoolean("profile_completed"));
                source.put("consent_updated_at", Objects.toString(row.getTimestamp("consent_updated_at"), ""));
            }
        }
        JsonNode supplement = JSON.createObjectNode();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT context_json::text FROM paceon_worker.analysis_inputs WHERE user_id=?" + (lock ? " FOR UPDATE" : ""))) {
            statement.setInt(1, userId);
            try (ResultSet row = statement.executeQuery()) {
                if (row.next()) supplement = JSON.readTree(row.getString(1));
            }
        }
        if (!supplement.isObject()) throw new IllegalArgumentException("Supplemental input must be an object");
        // Compatibility with old local checkpoints only: retired screening data
        // never enters model input, provenance, or initialization decisions.
        ((ObjectNode) supplement).remove("parq_positive");
        Set<String> permitted = Set.of("tz_offset_min", "effort_start_s", "prescriptions");
        var names = supplement.fieldNames();
        while (names.hasNext()) if (!permitted.contains(names.next())) throw new IllegalArgumentException("Unknown supplemental input");
        source.set("supplement", supplement);
        request.set("tz_offset_min", supplement.has("tz_offset_min") ? supplement.get("tz_offset_min") : JSON.valueToTree(timezone));
        ArrayNode runs = request.putArray("runs");
        ArrayNode metadata = source.putArray("runs");
        Map<Long, List<Chunk>> chunks = new LinkedHashMap<>();
        Map<Long, String> endedAt = new HashMap<>();
        String firstStarted = null;
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT id,run_uuid,run_type,rpe_cr10,prescription_id,started_at,ended_at,status,
                       expected_sample_count,last_sequence,stream_end_received_at
                FROM public.run_sessions WHERE user_id=? AND ended_at IS NOT NULL
                  AND stream_end_received_at IS NOT NULL
                  AND status IN ('ENDED','PROCESSING','COMPLETED','FAILED')
                ORDER BY started_at,id LIMIT 251
                """ + (lock ? " FOR UPDATE" : ""))) {
            statement.setInt(1, userId);
            try (ResultSet row = statement.executeQuery()) {
                while (row.next()) {
                    if (runs.size() >= 250) throw new InputUnavailable("HISTORY_LIMIT_REQUIRES_ARCHIVE_REPLAY");
                    long id = row.getLong("id");
                    String runId = row.getObject("run_uuid").toString();
                    String kind = row.getString("run_type").toLowerCase(Locale.ROOT);
                    Long prescriptionId = row.getObject("prescription_id", Long.class);
                    ObjectNode entry = runs.addObject().put("run_id", runId).put("run_session_id", id).put("run_kind", kind);
                    entry.set("rpe_cr10", JSON.valueToTree(row.getObject("rpe_cr10")));
                    if (prescriptionId == null) entry.putNull("prescription_id");
                    else entry.put("prescription_id", prescriptionId.toString());
                    JsonNode prescription = prescriptionId == null ? JSON.nullNode() : supplement.path("prescriptions").path(prescriptionId.toString());
                    entry.set("prescription", prescription.isMissingNode() ? JSON.nullNode() : prescription);
                    JsonNode effort = supplement.path("effort_start_s").path(Long.toString(id));
                    if (effort.isMissingNode()) {
                        entry.put("effort_start_s", 0);
                    } else entry.set("effort_start_s", effort);
                    if (row.getObject("last_sequence") == null || row.getInt("expected_sample_count") <= 0) {
                        throw new InputUnavailable("WAITING_RAW_COUNTS");
                    }
                    entry.put("last_sequence", row.getLong("last_sequence"));
                    entry.put("total_sample_count", row.getInt("expected_sample_count"));
                    entry.set("phone_events", phoneEvents(connection, id));
                    ObjectNode meta = entry.deepCopy();
                    meta.put("status", row.getString("status"));
                    meta.put("result_present", ServicePipeline.scalar(connection,
                            "SELECT run_session_id FROM public.run_results WHERE run_session_id=?", id) != null);
                    meta.put("started_at", Objects.toString(row.getTimestamp("started_at"), ""));
                    meta.put("ended_at", row.getTimestamp("ended_at").toInstant().toString());
                    endedAt.put(id, row.getTimestamp("ended_at").toInstant().toString());
                    if (firstStarted == null && row.getTimestamp("started_at") != null) {
                        firstStarted = row.getTimestamp("started_at").toInstant().toString();
                    }
                    List<Chunk> runChunks = chunks(connection, id, bodies);
                    chunks.put(id, runChunks);
                    long compressedTotal = chunks.values().stream().flatMap(List::stream)
                            .filter(chunk -> chunk.body() != null).mapToLong(chunk -> chunk.body().length).sum();
                    if (compressedTotal > MAX_BYTES) throw new InputUnavailable("INPUT_SIZE_LIMIT");
                    ArrayNode hashes = meta.putArray("chunks");
                    for (Chunk c : runChunks) hashes.addObject().put("id", c.id()).put("from", c.from()).put("to", c.to()).put("hash", c.hash());
                    metadata.add(meta);
                }
            }
        }
        if (runs.isEmpty()) throw new InputUnavailable("WAITING_ENDED_RUN");
        ObjectNode profile = (ObjectNode) source.get("profile");
        if (birthYear != null && firstStarted != null) profile.put("age", Instant.parse(firstStarted).atOffset(ZoneOffset.UTC).getYear() - birthYear);
        else profile.putNull("age");
        request.set("profile", source.path("profile_completed").asBoolean() && !profile.path("age").isNull()
                && !profile.path("height_cm").isNull() && !profile.path("weight_kg").isNull() ? profile : JSON.nullNode());
        source.put("tz_offset_min_default", timezone);
        source.put("current_present", ServicePipeline.scalar(connection,
                "SELECT user_id FROM public.runner_state_current WHERE user_id=?", userId) != null);
        return new Snapshot(userId, request, WorkerJson.sha256(WorkerJson.write(source)), chunks, endedAt);
    }

    /** Runs after the read transaction has ended; neither archive I/O nor model I/O holds row locks. */
    public ObjectNode materialize(Snapshot snapshot, Instant processedAt) throws IOException {
        ObjectNode request = snapshot.request().deepCopy();
        request.put("processed_at", processedAt.toString());
        int bytesRead = 0;
        for (JsonNode run : request.path("runs")) {
            long sid = run.path("run_session_id").longValue();
            List<Chunk> chunks = snapshot.chunks().get(sid);
            if (chunks.isEmpty()) throw new InputUnavailable("WAITING_RAW_CHUNKS");
            long last = run.path("last_sequence").longValue();
            long first = last - run.path("total_sample_count").longValue() + 1;
            if (first < 0) throw new IllegalArgumentException("Invalid end range");
            long cursor = first;
            for (Chunk chunk : chunks) {
                if (chunk.from() < first || chunk.to() > last || chunk.to() < chunk.from()) throw new IllegalArgumentException("Chunk outside end range");
                if (chunk.from() > cursor) throw new InputUnavailable("WAITING_RAW_CHUNKS");
                cursor = Math.max(cursor, chunk.to() + 1);
            }
            if (cursor != last + 1) throw new InputUnavailable("WAITING_RAW_CHUNKS");
            ArrayNode batches = ((ObjectNode) run).putArray("batches");
            boolean archived = chunks.stream().anyMatch(c -> c.body() == null);
            if (archived) {
                if (archive == null) throw new InputUnavailable("WAITING_ARCHIVE_CONFIGURATION");
                String rid = run.path("run_id").asText();
                var binding = new RawRunBinding(rid, snapshot.userId(), sid, 1, processedAt.toString(),
                        chunks.stream().map(Chunk::id).toList(), null);
                var ended = new RawRunEndedEvent(rid, rid, snapshot.userId(), snapshot.endedAt().get(sid),
                        Math.toIntExact(run.path("last_sequence").longValue()), run.path("total_sample_count").intValue(), "phone_ended");
                var events = archive.load(binding, ended).orElseThrow(() -> new InputUnavailable("WAITING_ARCHIVE_COMMIT"));
                for (JsonNode event : events) batches.add(event.path("raw_batch"));
            } else {
                for (Chunk chunk : chunks) {
                    byte[] raw;
                    try (var gzip = new GZIPInputStream(new ByteArrayInputStream(chunk.body()))) {
                        raw = gzip.readNBytes(8_000_001);
                    }
                    bytesRead += raw.length;
                    if (raw.length > 8_000_000 || bytesRead > MAX_BYTES) throw new InputUnavailable("INPUT_SIZE_LIMIT");
                    if (!WorkerJson.sha256(raw).equals(chunk.hash())) throw new IllegalArgumentException("Chunk body hash differs");
                    JsonNode batch = WorkerJson.read(raw);
                    if (!run.path("run_id").asText().equals(batch.path("clientRunId").asText())
                            || !chunk.id().equals(batch.path("batchId").asText())
                            || chunk.from() != batch.path("sequenceStart").asLong(-1)
                            || chunk.to() != batch.path("sequenceEnd").asLong(-1)) {
                        throw new IllegalArgumentException("Chunk identity/range differs");
                    }
                    batches.add(batch);
                }
            }
        }
        if (WorkerJson.write(request).length > MAX_BYTES) throw new InputUnavailable("INPUT_SIZE_LIMIT");
        return request;
    }

    private List<Chunk> chunks(Connection connection, long id, boolean bodies) throws SQLException {
        List<Chunk> result = new ArrayList<>();
        try (var sql = connection.prepareStatement("SELECT batch_id,seq_from,seq_to,body_hash,"
                + (bodies ? "CASE WHEN octet_length(body)<=8000000 THEN body END AS body,octet_length(body)" : "NULL::bytea AS body,0")
                + " FROM public.run_chunks WHERE run_session_id=? ORDER BY seq_from,seq_to,batch_id LIMIT 10001")) {
            sql.setLong(1, id);
            sql.setFetchSize(1);
            long bytes = 0;
            try (var row = sql.executeQuery()) {
                while (row.next()) {
                    if (result.size() >= 10000) throw new InputUnavailable("CHUNK_COUNT_LIMIT");
                    bytes += row.getLong(6);
                    if (row.getLong(6) > 8_000_000 || bytes > MAX_BYTES) throw new InputUnavailable("INPUT_SIZE_LIMIT");
                    result.add(new Chunk(row.getObject(1).toString(), row.getLong(2), row.getLong(3), row.getString(4), row.getBytes(5)));
                }
            }
        }
        return List.copyOf(result);
    }

    private ArrayNode phoneEvents(Connection connection, long id) throws SQLException {
        ArrayNode result = JSON.createArrayNode();
        try (var sql = connection.prepareStatement("SELECT occurred_at_ms,event_type,segment_no FROM public.phone_events WHERE run_session_id=? ORDER BY occurred_at_ms,id LIMIT 10001")) {
            sql.setLong(1, id);
            try (var row = sql.executeQuery()) {
                while (row.next()) {
                    if (result.size() >= 10000) throw new InputUnavailable("PHONE_EVENT_LIMIT");
                    ObjectNode event = result.addObject().put("t_ms", row.getLong(1)).put("type", row.getString(2).toLowerCase(Locale.ROOT));
                    event.set("segment_idx", JSON.valueToTree(row.getObject(3)));
                    event.putNull("payload");
                }
            }
        }
        return result;
    }

    public static final class InputUnavailable extends RuntimeException {
        public InputUnavailable(String reason) { super(reason); }
    }
}
