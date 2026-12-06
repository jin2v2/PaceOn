package com.isixs.paceon.worker.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.WorkerJson;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** No Kafka operation runs inside a JDBC transaction. Crash after ACK can redeliver the same event ID. */
public final class ReportOutbox {
    @FunctionalInterface public interface Publisher { void send(UUID eventId, String key, String payload) throws Exception; }
    private final ServicePipeline.Connections connections;
    private final Publisher publisher;
    public ReportOutbox(ServicePipeline.Connections connections, Publisher publisher) {
        this.connections = connections;
        this.publisher = publisher;
    }

    record Pending(UUID id, int userId, long sessionId, String payload) { }

    public int drain(int limit) throws Exception {
        int sent = 0;
        try (Connection c = connections.open()) {
            // Namespace lock 0 serializes dispatchers only. Per-user locks also serialize against analysis.
            if (!ServicePipeline.lock(c, 0)) return 0;
            try {
                List<Pending> pending = new ArrayList<>();
                try (var sql = c.prepareStatement("""
                        SELECT event_id,user_id,run_session_id,payload::text FROM paceon_worker.report_outbox
                        WHERE sent_at IS NULL AND cancelled_at IS NULL ORDER BY created_at,event_id LIMIT ?
                        """)) {
                    sql.setInt(1, limit);
                    try (var row = sql.executeQuery()) {
                        while (row.next()) pending.add(new Pending(row.getObject(1, UUID.class), row.getInt(2), row.getLong(3), row.getString(4)));
                    }
                }
                for (Pending entry : pending) {
                    if (!ServicePipeline.lock(c, entry.userId())) continue;
                    try {
                        JsonNode payload = WorkerJson.read(entry.payload().getBytes(StandardCharsets.UTF_8));
                        boolean current;
                        try (var sql = c.prepareStatement("""
                                SELECT r.processed_at FROM public.run_results r
                                JOIN public.run_sessions s ON s.id=r.run_session_id
                                JOIN public.users u ON u.id=s.user_id
                                JOIN paceon_worker.report_outbox o ON o.event_id=?
                                WHERE r.run_session_id=? AND s.user_id=? AND s.status='COMPLETED'
                                  AND u.is_active AND u.consent_granted AND o.sent_at IS NULL AND o.cancelled_at IS NULL
                                """)) {
                            sql.setObject(1, entry.id()); sql.setLong(2, entry.sessionId()); sql.setInt(3, entry.userId());
                            try (var row = sql.executeQuery()) {
                                current = row.next() && row.getTimestamp(1).toInstant().equals(Instant.parse(payload.path("processed_at").asText()));
                            }
                        }
                        if (!current) {
                            ServicePipeline.execute(c, "UPDATE paceon_worker.report_outbox SET cancelled_at=now() WHERE event_id=? AND sent_at IS NULL", entry.id());
                            continue;
                        }
                        publisher.send(entry.id(), payload.path("run_id").asText(), entry.payload());
                        ServicePipeline.execute(c, "UPDATE paceon_worker.report_outbox SET sent_at=now() WHERE event_id=?", entry.id());
                        sent++;
                    } finally { ServicePipeline.unlock(c, entry.userId()); }
                }
            } finally { ServicePipeline.unlock(c, 0); }
        }
        return sent;
    }
}
