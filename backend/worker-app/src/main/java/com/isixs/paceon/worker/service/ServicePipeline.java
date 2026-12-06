package com.isixs.paceon.worker.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Polling is also reconciliation: missing Kafka notifications and late RPE cannot strand a run. */
public final class ServicePipeline {
    static final int LOCK_NAMESPACE = 736201;
    @FunctionalInterface public interface Connections { Connection open() throws SQLException; }
    public interface Model {
        JsonNode info() throws IOException;
        JsonNode analyze(JsonNode request) throws IOException;
    }
    private final Connections connections;
    private final ServiceInputs inputs;
    private final Model model;
    private final RankingSnapshotService rankingSnapshotService;

    public ServicePipeline(Connections connections, ServiceInputs inputs, Model model) {
        this(connections, inputs, model, new RankingSnapshotService());
    }

    ServicePipeline(
            Connections connections,
            ServiceInputs inputs,
            Model model,
            RankingSnapshotService rankingSnapshotService
    ) {
        this.connections = connections;
        this.inputs = inputs;
        this.model = model;
        this.rankingSnapshotService = rankingSnapshotService;
    }

    public List<Integer> candidates(int limit) throws SQLException {
        return candidates(limit, Duration.ZERO);
    }

    public List<Integer> candidates(int limit, Duration retryBackoff) throws SQLException {
        if (retryBackoff == null || retryBackoff.isNegative()) {
            throw new IllegalArgumentException("Retry backoff must not be negative");
        }
        try (Connection c = connections.open(); var sql = c.prepareStatement("""
                SELECT u.id FROM public.users u
                LEFT JOIN paceon_worker.analysis_checkpoints p ON p.user_id=u.id
                WHERE u.is_active AND u.consent_granted AND EXISTS (
                    SELECT 1 FROM public.run_sessions r WHERE r.user_id=u.id AND r.ended_at IS NOT NULL
                    AND r.stream_end_received_at IS NOT NULL AND r.status IN ('ENDED','PROCESSING','COMPLETED','FAILED'))
                AND (p.last_status IS DISTINCT FROM 'RETRY_ANALYSIS_ERROR' OR p.checked_at <= ?)
                ORDER BY p.checked_at NULLS FIRST,u.id LIMIT ?
                """)) {
            sql.setTimestamp(1, Timestamp.from(Instant.now().minus(retryBackoff)));
            sql.setInt(2, limit);
            try (var rows = sql.executeQuery()) {
                List<Integer> ids = new ArrayList<>();
                while (rows.next()) ids.add(rows.getInt(1));
                return ids;
            }
        }
    }

    public String process(int userId) throws SQLException, IOException {
        try (Connection c = connections.open()) {
            if (!lock(c, userId)) return "BUSY";
            try {
                JsonNode info = model.info();
                WorkerJson.fields(info, "adapter_version", "algo_version", "config_hash");
                for (String name : List.of("adapter_version", "algo_version", "config_hash")) WorkerJson.text(info, name);
                c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                c.setAutoCommit(false);
                ServiceInputs.Snapshot before = inputs.read(c, userId, false, false);
                String fingerprint = fingerprint(before, info);
                String previous = scalar(c, "SELECT input_fingerprint FROM paceon_worker.analysis_checkpoints WHERE user_id=?", userId);
                String previousStatus = scalar(c, "SELECT last_status FROM paceon_worker.analysis_checkpoints WHERE user_id=?", userId);
                if (canReuseCheckpoint(fingerprint, previous, previousStatus)) {
                    execute(c, "UPDATE paceon_worker.analysis_checkpoints SET checked_at=now() WHERE user_id=?", userId);
                    c.commit();
                    return "UNCHANGED";
                }
                // Fetch bodies only when the metadata or model version actually changed.
                before = inputs.read(c, userId, false, true);
                c.commit();
                c.setAutoCommit(true);
                ObjectNode request = inputs.materialize(before, Instant.now().truncatedTo(ChronoUnit.MICROS));
                JsonNode output = model.analyze(request);
                validate(request, output, info);
                // The API's RPE/chunk writes use the same service session rows. Lock and compare again.
                c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                c.setAutoCommit(false);
                execute(c, "SET LOCAL lock_timeout = '3s'");
                ServiceInputs.Snapshot now = inputs.read(c, userId, true, false);
                if (!before.fingerprint().equals(now.fingerprint())) {
                    c.rollback();
                    c.setAutoCommit(true);
                    recordStatus(c, userId, "RETRY_INPUT_CHANGED");
                    return "RETRY_INPUT_CHANGED";
                }
                persist(c, userId, output);
                // Include our resulting session/result presence in the checkpoint, so the next poll is a no-op.
                String committedFingerprint = fingerprint(inputs.read(c, userId, false, false), info);
                execute(c, """
                        INSERT INTO paceon_worker.analysis_checkpoints(user_id,input_fingerprint,output_json,last_status,checked_at)
                        VALUES (?,?,?::jsonb,?,now()) ON CONFLICT(user_id) DO UPDATE SET
                        input_fingerprint=excluded.input_fingerprint,output_json=excluded.output_json,
                        last_status=excluded.last_status,checked_at=excluded.checked_at
                        """, userId, committedFingerprint, output.toString(), output.path("state_status").asText());
                c.commit();
                return "COMMITTED";
            } catch (ServiceInputs.InputUnavailable ex) {
                if (!c.getAutoCommit()) c.rollback();
                c.setAutoCommit(true);
                recordStatus(c, userId, ex.getMessage());
                return ex.getMessage();
            } catch (SQLException | IOException | RuntimeException ex) {
                if (!c.getAutoCommit()) c.rollback();
                c.setAutoCommit(true);
                recordStatus(c, userId, "RETRY_ANALYSIS_ERROR");
                throw ex;
            } finally {
                if (!c.getAutoCommit()) { c.rollback(); c.setAutoCommit(true); }
                unlock(c, userId);
            }
        }
    }

    static String fingerprint(ServiceInputs.Snapshot snapshot, JsonNode info) throws IOException {
        return WorkerJson.sha256(WorkerJson.write(Map.of("source", snapshot.fingerprint(), "model", info)));
    }

    static boolean canReuseCheckpoint(String fingerprint, String previousFingerprint, String previousStatus) {
        return fingerprint.equals(previousFingerprint) && !"RETRY_ANALYSIS_ERROR".equals(previousStatus);
    }

    static void validate(JsonNode request, JsonNode output, JsonNode info) {
        WorkerJson.fields(output, "protocol_version", "user_id", "request_sha256", "adapter_version", "algo_version",
                "config_hash", "state_status", "current", "full_state", "results", "test_status");
        if (WorkerJson.integer(output, "protocol_version", 3) != 3
                || WorkerJson.integer(output, "user_id", 1) != request.path("user_id").asInt()
                || !output.path("results").isArray() || output.path("results").size() != request.path("runs").size()) {
            throw new IllegalArgumentException("Model result identity/count differs");
        }
        for (String field : List.of("adapter_version", "algo_version", "config_hash")) {
            if (!info.path(field).equals(output.path(field))) throw new IllegalArgumentException("Model version changed during analysis");
        }
        Map<Long, String> expected = new HashMap<>();
        for (JsonNode run : request.path("runs")) expected.put(run.path("run_session_id").asLong(), run.path("run_id").asText());
        for (JsonNode result : output.path("results")) {
            WorkerJson.fields(result, "run_id", "run_session_id", "status", "reason", "result_row");
            long sid = WorkerJson.integer(result, "run_session_id", 1);
            if (!result.path("run_id").asText().equals(expected.remove(sid))) throw new IllegalArgumentException("Foreign/duplicate result");
            String status = WorkerJson.text(result, "status");
            if (!Set.of("COMPLETED", "WAITING", "INVALID").contains(status)) throw new IllegalArgumentException("Unknown result status");
            JsonNode row = result.path("result_row");
            if (!"COMPLETED".equals(status)) {
                if (!row.isNull()) throw new IllegalArgumentException("Incomplete analysis has a result row");
                continue;
            }
            WorkerJson.fields(row, "run_session_id", "distance_m", "elapsed_s", "duration_s", "avg_pace_sec_per_km",
                    "avg_hr_bpm", "report_json", "processed_at");
            if (WorkerJson.integer(row, "run_session_id", 1) != sid || !row.path("report_json").isObject()
                    || !result.path("run_id").asText().equals(row.path("report_json").path("run_id").asText())
                    || !Instant.parse(row.path("processed_at").asText()).equals(Instant.parse(request.path("processed_at").asText()))) {
                throw new IllegalArgumentException("Report identity/timestamp differs");
            }
            best1KmPace(row.path("report_json"));
            for (String field : List.of("distance_m", "elapsed_s", "duration_s", "avg_pace_sec_per_km", "avg_hr_bpm")) {
                JsonNode number = row.path(field);
                boolean nullable = field.startsWith("avg_");
                if (nullable && number.isNull()) continue;
                if (!number.isNumber() || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0
                        || number.doubleValue() > (field.equals("avg_hr_bpm") ? 32767 : field.equals("distance_m") ? 99_999_999 : Integer.MAX_VALUE)
                        || (!field.equals("distance_m") && !number.isIntegralNumber())) {
                    throw new IllegalArgumentException("Invalid report numeric field");
                }
            }
        }
        JsonNode current = output.path("current");
        JsonNode tests = output.path("test_status");
        if (!tests.isObject() || !Set.of("NOT_STARTED", "IN_PROGRESS", "READY")
                .contains(tests.path("initialization_status").asText()) || !tests.path("tests").isObject()) {
            throw new IllegalArgumentException("Invalid test analysis projection");
        }
        ServiceStateContract.validate(current, output.path("full_state"), tests, request.path("user_id").asInt());
    }

    private void persist(Connection c, int userId, JsonNode output) throws SQLException, IOException {
        for (JsonNode result : output.path("results")) {
            long sid = result.path("run_session_id").longValue();
            if (!"COMPLETED".equals(result.path("status").asText())) {
                execute(c, "DELETE FROM public.run_results WHERE run_session_id=?", sid);
                execute(c, "UPDATE public.run_sessions SET status=? WHERE id=? AND user_id=?",
                        "INVALID".equals(result.path("status").asText()) ? "FAILED" : "PROCESSING", sid, userId);
                execute(c, "UPDATE paceon_worker.report_outbox SET cancelled_at=now() WHERE run_session_id=? AND sent_at IS NULL AND cancelled_at IS NULL", sid);
                continue;
            }
            JsonNode row = result.path("result_row");
            Integer best1KmPace = best1KmPace(row.path("report_json"));
            String previous = scalar(c, "SELECT report_json::text FROM public.run_results WHERE run_session_id=?", sid);
            boolean changed = previous == null || !WorkerJson.read(previous.getBytes(StandardCharsets.UTF_8)).equals(row.path("report_json"));
            if (changed) {
                execute(c, """
                        INSERT INTO public.run_results(run_session_id,distance_m,elapsed_s,duration_s,avg_pace_sec_per_km,avg_hr_bpm,best_1km_pace,report_json,processed_at)
                        VALUES (?,?,?,?,?,?,?,?::jsonb,?) ON CONFLICT(run_session_id) DO UPDATE SET
                        distance_m=excluded.distance_m,elapsed_s=excluded.elapsed_s,duration_s=excluded.duration_s,
                        avg_pace_sec_per_km=excluded.avg_pace_sec_per_km,avg_hr_bpm=excluded.avg_hr_bpm,best_1km_pace=excluded.best_1km_pace,
                        report_json=excluded.report_json,processed_at=excluded.processed_at
                        """, sid, row.path("distance_m").decimalValue(), row.path("elapsed_s").intValue(), row.path("duration_s").intValue(),
                        numberOrNull(row.path("avg_pace_sec_per_km")), numberOrNull(row.path("avg_hr_bpm")), best1KmPace,
                        row.path("report_json").toString(), Timestamp.from(Instant.parse(row.path("processed_at").asText())));
                execute(c, "UPDATE paceon_worker.report_outbox SET cancelled_at=now() WHERE run_session_id=? AND sent_at IS NULL AND cancelled_at IS NULL", sid);
                ObjectNode event = ServiceInputs.JSON.createObjectNode().put("run_id", result.path("run_id").asText())
                        .put("run_session_id", sid).put("user_id", userId).put("processed_at", row.path("processed_at").asText()).put("report_status", "READY");
                UUID eventId = UUID.nameUUIDFromBytes(WorkerJson.write(event));
                execute(c, "INSERT INTO paceon_worker.report_outbox(event_id,user_id,run_session_id,payload) VALUES (?,?,?,?::jsonb) ON CONFLICT DO NOTHING",
                        eventId, userId, sid, event.toString());
            }
            execute(c, "UPDATE public.run_sessions SET status='COMPLETED' WHERE id=? AND user_id=?", sid, userId);
        }
        rankingSnapshotService.recompute(c, userId);
        JsonNode current = output.path("current");
        if (current.isNull()) execute(c, "DELETE FROM public.runner_state_current WHERE user_id=?", userId);
        else execute(c, """
                INSERT INTO public.runner_state_current(user_id,state_json,updated_at) VALUES (?,?::jsonb,now())
                ON CONFLICT(user_id) DO UPDATE SET state_json=excluded.state_json,updated_at=excluded.updated_at
                """, userId, current.path("state_json").toString());
    }

    /** Maps the model's full 1 km split pace to the integer ranking projection. */
    static Integer best1KmPace(JsonNode reportJson) {
        JsonNode split = reportJson.get("best_km_split");
        if (split == null || split.isNull()) return null;
        if (!split.isObject()) throw new IllegalArgumentException("Invalid best_km_split");
        JsonNode pace = split.get("pace_sec_km");
        if (pace == null || pace.isNull() || !pace.isNumber()
                || !Double.isFinite(pace.doubleValue()) || pace.doubleValue() <= 0) {
            throw new IllegalArgumentException("Invalid best_km_split pace");
        }
        long rounded = Math.round(pace.doubleValue());
        if (rounded <= 0 || rounded > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid best_km_split pace");
        }
        return Math.toIntExact(rounded);
    }

    private static Integer numberOrNull(JsonNode node) { return node.isNull() ? null : node.intValue(); }
    static boolean lock(Connection c, int userId) throws SQLException {
        try (var sql = c.prepareStatement("SELECT pg_try_advisory_lock(?,?)")) {
            sql.setInt(1, LOCK_NAMESPACE); sql.setInt(2, userId);
            try (var row = sql.executeQuery()) { row.next(); return row.getBoolean(1); }
        }
    }
    static void unlock(Connection c, int userId) throws SQLException {
        execute(c, "SELECT pg_advisory_unlock(?,?)", LOCK_NAMESPACE, userId);
    }
    static void execute(Connection c, String query, Object... values) throws SQLException {
        try (var sql = c.prepareStatement(query)) {
            for (int i = 0; i < values.length; i++) sql.setObject(i + 1, values[i]);
            sql.setQueryTimeout(10);
            sql.execute();
        }
    }
    static String scalar(Connection c, String query, Object... values) throws SQLException {
        try (var sql = c.prepareStatement(query)) {
            for (int i = 0; i < values.length; i++) sql.setObject(i + 1, values[i]);
            sql.setQueryTimeout(10);
            try (var row = sql.executeQuery()) { return row.next() ? row.getString(1) : null; }
        }
    }
    static void recordStatus(Connection c, int userId, String status) throws SQLException {
        execute(c, """
                INSERT INTO paceon_worker.analysis_checkpoints(user_id,last_status) VALUES (?,?)
                ON CONFLICT(user_id) DO UPDATE SET last_status=excluded.last_status,checked_at=now()
                """, userId, status);
    }
}
