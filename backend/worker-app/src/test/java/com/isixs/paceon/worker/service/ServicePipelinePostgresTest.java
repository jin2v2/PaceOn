package com.isixs.paceon.worker.service;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.isixs.paceon.worker.running.WorkerJson;
import com.isixs.paceon.worker.running.lake.LocalLakeStore;
import com.isixs.paceon.worker.running.raw.HdfsRawRunInputSource;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/** Real JDBC + loopback Python. The opt-in target must be a disposable, explicitly named test DB. */
@EnabledIfEnvironmentVariable(named="PACEON_SERVICE_TEST_JDBC_URL", matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/paceon_worker_test")
@EnabledIfEnvironmentVariable(named="PACEON_TEST_PYTHON", matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ServicePipelinePostgresTest {
    @TempDir static Path temporary;
    Process server;
    ServiceModelClient model;
    ServicePipeline.Connections connections;
    ServicePipeline pipeline;
    JsonNode fixture;
    URI modelOrigin;
    static final String TEST_TOKEN = "isolated-worker-model-contract-test-token-12345";

    @BeforeAll void start() throws Exception {
        assertThat(System.getenv("PACEON_SERVICE_TEST_ALLOW_RESET")).isEqualTo("true");
        connections = () -> DriverManager.getConnection(System.getenv("PACEON_SERVICE_TEST_JDBC_URL"),
                System.getenv("PACEON_SERVICE_TEST_DB_USER"), System.getenv("PACEON_SERVICE_TEST_DB_PASSWORD"));
        try (var c = connections.open()) {
            assertThat(c.getCatalog()).isEqualTo("paceon_worker_test");
            ServicePipeline.execute(c, "DROP SCHEMA IF EXISTS paceon_worker CASCADE");
            executeResource(c, "/service/service-schema.sql");
            executeResource(c, "/db/migration/worker/V3__worker_pipeline_schema.sql");
            executeResource(c, "/db/migration/worker/R__worker_views.sql");
        }
        Path exported = temporary.resolve("request.json");
        Path exportLog = temporary.resolve("export.log");
        Process export = python("-m", "paceon_model_service.service_fixture", exported.toString(), temporary.resolve("lake").toString())
                .redirectErrorStream(true).redirectOutput(exportLog.toFile()).start();
        try {
            assertThat(export.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(export.exitValue()).withFailMessage(Files.readString(exportLog)).isZero();
        } finally { if (export.isAlive()) export.destroyForcibly(); }
        fixture = WorkerJson.read(Files.readAllBytes(exported));
        Path ready = temporary.resolve("ready.json");
        Path errors = temporary.resolve("model.log");
        server = python("-m", "paceon_model_service.server", "--port", "0")
                .redirectOutput(ready.toFile()).redirectError(errors.toFile()).start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (server.isAlive() && Files.size(ready) == 0 && System.nanoTime() < deadline) Thread.sleep(25);
        assertThat(server.isAlive()).withFailMessage(Files.readString(errors)).isTrue();
        int port = WorkerJson.read(Files.readAllBytes(ready)).path("port").asInt();
        modelOrigin = URI.create("http://127.0.0.1:" + port);
        model = new ServiceModelClient(modelOrigin, TEST_TOKEN, Set.of("127.0.0.1"), false);
        pipeline = pipeline(model);
    }

    @AfterAll void stop() throws Exception {
        if (server != null) {
            server.destroy();
            if (!server.waitFor(5, TimeUnit.SECONDS)) server.destroyForcibly();
        }
    }

    @BeforeEach void seed() throws Exception {
        try (var c = connections.open()) {
            ServicePipeline.execute(c, "TRUNCATE paceon_worker.report_outbox,paceon_worker.analysis_checkpoints,paceon_worker.analysis_inputs,public.user_badges,public.rankings,public.runner_state_current,public.run_results,public.phone_events,public.run_chunks,public.run_sessions,public.prescriptions,public.users");
            ServicePipeline.execute(c, "INSERT INTO public.users VALUES (7,1992,175,72,true,true,true,'2026-09-01T00:00:00Z','2026-09-01T00:00:00Z')");
            ObjectNode context = ServiceInputs.JSON.createObjectNode().put("tz_offset_min", 540);
            ServicePipeline.execute(c, "INSERT INTO public.prescriptions(id,user_id) VALUES (501,7)");
            ObjectNode efforts = context.putObject("effort_start_s");
            ObjectNode prescriptions = context.putObject("prescriptions");
            for (JsonNode run : fixture.path("runs")) {
                long sid = run.path("run_session_id").asLong();
                JsonNode batches = run.path("batches");
                JsonNode first = batches.get(0).path("samples").get(0);
                JsonNode lastBatch = batches.get(batches.size() - 1);
                JsonNode last = lastBatch.path("samples").get(lastBatch.path("samples").size() - 1);
                ServicePipeline.execute(c, """
                        INSERT INTO public.run_sessions VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                        """, sid, UUID.fromString(run.path("run_id").asText()), 7, run.path("run_kind").asText().toUpperCase(Locale.ROOT),
                        "ENDED", run.path("prescription_id").isNull() ? null : run.path("prescription_id").asLong(),
                        run.path("rpe_cr10").asInt(), Timestamp.from(Instant.parse(first.path("capturedAt").asText())),
                        Timestamp.from(Instant.parse(last.path("capturedAt").asText())), run.path("total_sample_count").asInt(),
                        run.path("last_sequence").asLong(), Timestamp.from(Instant.parse(last.path("capturedAt").asText())));
                efforts.set(Long.toString(sid), run.path("effort_start_s"));
                if (!run.path("prescription").isNull()) prescriptions.set(run.path("prescription_id").asText(), run.path("prescription"));
                for (JsonNode batch : batches) {
                    byte[] bytes = WorkerJson.write(batch);
                    var output = new ByteArrayOutputStream();
                    try (var gzip = new GZIPOutputStream(output)) { gzip.write(bytes); }
                    ServicePipeline.execute(c, "INSERT INTO public.run_chunks VALUES (?,?,?,?,?,?)", sid,
                            UUID.fromString(batch.path("batchId").asText()), batch.path("sequenceStart").asLong(),
                            batch.path("sequenceEnd").asLong(), output.toByteArray(), WorkerJson.sha256(bytes));
                }
            }
            ServicePipeline.execute(c, "INSERT INTO paceon_worker.analysis_inputs(user_id,context_json) VALUES (7,?::jsonb)", context.toString());
        }
    }

    @Test void completeHistoryWritesExistingServiceRowsAndReplayDoesNotDoubleApply() throws Exception {
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT count(*) FROM public.run_results")).isEqualTo("4");
        assertThat(scalar("SELECT count(*) FROM public.run_sessions WHERE status='COMPLETED'")).isEqualTo("4");
        assertThat(scalar("SELECT state_json->>'tier' FROM public.runner_state_current WHERE user_id=7")).isEqualTo("intermediate");
        assertThat(scalar("SELECT jsonb_exists(state_json,'hr_vo2_baseline') FROM public.runner_state_current WHERE user_id=7")).isEqualTo("f");
        String state = scalar("SELECT state_json::text FROM public.runner_state_current WHERE user_id=7");
        assertThat(pipeline(model).process(7)).isEqualTo("UNCHANGED");
        assertThat(scalar("SELECT count(*) FROM paceon_worker.report_outbox")).isEqualTo("4");
        assertThat(scalar("SELECT state_json::text FROM public.runner_state_current WHERE user_id=7")).isEqualTo(state);
        List<UUID> sent = new ArrayList<>();
        ReportOutbox outbox = new ReportOutbox(connections, (id, key, value) -> {
            JsonNode event = WorkerJson.read(value.getBytes(StandardCharsets.UTF_8));
            assertThat(key).isEqualTo(event.path("run_id").asText());
            assertThat(event.path("report_status").asText()).isEqualTo("READY");
            assertThat(scalar("SELECT count(*) FROM public.run_results")).isEqualTo("4");
            sent.add(id);
        });
        assertThat(outbox.drain(10)).isEqualTo(4);
        assertThat(outbox.drain(10)).isZero();
        assertThat(sent).doesNotHaveDuplicates();
    }

    @Test void persistsRoundedBestPaceAndOverwritesItWithNullOnReprocessing() throws Exception {
        AtomicInteger analysisCount = new AtomicInteger();
        ServicePipeline.Model changing = new ServicePipeline.Model() {
            public JsonNode info() throws IOException { return model.info(); }

            public JsonNode analyze(JsonNode request) throws IOException {
                ObjectNode output = (ObjectNode) model.analyze(request).deepCopy();
                int attempt = analysisCount.getAndIncrement();
                for (JsonNode result : output.path("results")) {
                    if (!"COMPLETED".equals(result.path("status").asText())) continue;
                    ObjectNode report = (ObjectNode) result.path("result_row").path("report_json");
                    if (attempt == 0) {
                        report.putObject("best_km_split").put("pace_sec_km", 299.5);
                    } else if (attempt == 1) {
                        report.putObject("best_km_split").put("pace_sec_km", 299.4);
                    } else {
                        report.putNull("best_km_split");
                    }
                    break;
                }
                return output;
            }
        };

        assertThat(pipeline(changing).process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT best_1km_pace FROM public.run_results WHERE run_session_id=101"))
                .isEqualTo("300");
        assertThat(scalar("SELECT jsonb_exists(report_json,'km_splits') FROM public.run_results WHERE run_session_id=101"))
                .isEqualTo("t");

        sql("UPDATE public.run_sessions SET rpe_cr10=6 WHERE id=101");
        assertThat(pipeline(changing).process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT best_1km_pace FROM public.run_results WHERE run_session_id=101"))
                .isEqualTo("299");

        sql("UPDATE public.run_sessions SET rpe_cr10=7 WHERE id=101");
        assertThat(pipeline(changing).process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT best_1km_pace FROM public.run_results WHERE run_session_id=101")).isNull();
        assertThat(scalar("SELECT report_json->'best_km_split' FROM public.run_results WHERE run_session_id=101"))
                .isEqualTo("null");
    }

    @Test void rpeArrivingDuringModelCallPreventsStaleCommitAndReconcilesWithoutKafka() throws Exception {
        ServicePipeline.Model changing = afterModel(() -> sql("UPDATE public.run_sessions SET rpe_cr10=6 WHERE id=104"));
        assertThat(pipeline(changing).process(7)).isEqualTo("RETRY_INPUT_CHANGED");
        assertThat(scalar("SELECT count(*) FROM public.run_results")).isEqualTo("0");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT report_json->'rpe'->>'value' FROM public.run_results WHERE run_session_id=104")).isEqualTo("6");
    }

    @Test void historicalRpeRebuildsLaterStateAndSupersedesUnsentEvents() throws Exception {
        pipeline.process(7);
        String before = scalar("SELECT state_json->'load' FROM public.runner_state_current WHERE user_id=7");
        sql("UPDATE public.run_sessions SET rpe_cr10=5 WHERE id=101");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT state_json->'load' FROM public.runner_state_current WHERE user_id=7")).isNotEqualTo(before);
        assertThat(scalar("SELECT count(*) FROM paceon_worker.report_outbox WHERE sent_at IS NULL AND cancelled_at IS NULL")).isEqualTo("4");
        assertThat(pipeline.process(7)).isEqualTo("UNCHANGED");
    }

    @Test void consentRevocationDuringAnalysisCannotWriteOrPublishResults() throws Exception {
        ServicePipeline.Model changing = afterModel(() -> sql("UPDATE public.users SET consent_granted=false WHERE id=7"));
        assertThat(pipeline(changing).process(7)).isEqualTo("CONSENT_OR_USER_UNAVAILABLE");
        assertThat(scalar("SELECT count(*) FROM public.run_results")).isEqualTo("0");
        assertThat(new ReportOutbox(connections, (id, key, body) -> fail("Unexpected publication")).drain(10)).isZero();
    }

    @Test void outboxSurvivesFailedPublicationAndKeepsEventIdOnRetry() throws Exception {
        pipeline.process(7);
        List<UUID> ids = new ArrayList<>();
        ReportOutbox failing = new ReportOutbox(connections, (id, key, payload) -> { ids.add(id); throw new IOException("broker unavailable"); });
        assertThatThrownBy(() -> failing.drain(10)).isInstanceOf(IOException.class);
        assertThat(scalar("SELECT count(*) FROM paceon_worker.report_outbox WHERE sent_at IS NOT NULL")).isEqualTo("0");
        ReportOutbox retry = new ReportOutbox(connections, (id, key, payload) -> ids.add(id));
        assertThat(retry.drain(10)).isEqualTo(4);
        assertThat(ids.get(0)).isEqualTo(ids.get(1));
    }

    @Test void databaseFailureRollsBackReportsStatusStateAndOutboxTogether() throws Exception {
        sql("ALTER TABLE paceon_worker.report_outbox ADD CONSTRAINT injected_test_failure CHECK (user_id<>7)");
        try {
            assertThatThrownBy(() -> pipeline.process(7)).isInstanceOf(SQLException.class);
            assertThat(scalar("SELECT count(*) FROM public.run_results")).isEqualTo("0");
            assertThat(scalar("SELECT count(*) FROM public.run_sessions WHERE status='ENDED'")).isEqualTo("4");
            assertThat(scalar("SELECT count(*) FROM public.runner_state_current")).isEqualTo("0");
        } finally { sql("ALTER TABLE paceon_worker.report_outbox DROP CONSTRAINT injected_test_failure"); }
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
    }

    @Test void twoWorkersCannotAnalyzeSameUserConcurrently() throws Exception {
        try (var c = connections.open()) {
            assertThat(ServicePipeline.lock(c, 7)).isTrue();
            try { assertThat(pipeline.process(7)).isEqualTo("BUSY"); }
            finally { ServicePipeline.unlock(c, 7); }
        }
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
    }

    @Test void missingPrescriptionIsVisibleAndSupplyingItReleasesPendingRun() throws Exception {
        String context = scalar("SELECT context_json::text FROM paceon_worker.analysis_inputs WHERE user_id=7");
        sql("UPDATE paceon_worker.analysis_inputs SET context_json=context_json - 'prescriptions' WHERE user_id=7");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT status FROM public.run_sessions WHERE id=104")).isEqualTo("PROCESSING");
        assertThat(scalar("SELECT output_json->>'state_status' FROM paceon_worker.analysis_checkpoints WHERE user_id=7")).isEqualTo("WAITING_PRESCRIPTION");
        try (var c = connections.open()) { ServicePipeline.execute(c, "UPDATE paceon_worker.analysis_inputs SET context_json=?::jsonb WHERE user_id=7", context); }
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT status FROM public.run_sessions WHERE id=104")).isEqualTo("COMPLETED");
    }

    @Test void corruptCompressedChunkIsRejectedBeforeAnyReportWrite() throws Exception {
        sql("UPDATE public.run_chunks SET body_hash=repeat('0',64) WHERE run_session_id=101");
        assertThatThrownBy(() -> pipeline.process(7)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("hash");
        assertThat(scalar("SELECT count(*) FROM public.run_results")).isEqualTo("0");
    }

    @Test void malformedStateCannotReplaceCommittedReportsStateOrNotifications() throws Exception {
        pipeline.process(7);
        String state = scalar("SELECT state_json::text FROM public.runner_state_current WHERE user_id=7");
        String report = scalar("SELECT report_json::text FROM public.run_results WHERE run_session_id=104");
        sql("UPDATE public.run_sessions SET rpe_cr10=6 WHERE id=104");
        ServicePipeline.Model incomplete = new ServicePipeline.Model() {
            public JsonNode info() throws IOException { return model.info(); }
            public JsonNode analyze(JsonNode request) throws IOException {
                JsonNode result = model.analyze(request);
                ((ObjectNode) result.path("current").path("state_json")).remove("vdot");
                return result;
            }
        };
        assertThatThrownBy(() -> pipeline(incomplete).process(7))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("vdot");
        assertThat(scalar("SELECT state_json::text FROM public.runner_state_current WHERE user_id=7")).isEqualTo(state);
        assertThat(scalar("SELECT report_json::text FROM public.run_results WHERE run_session_id=104")).isEqualTo(report);
        assertThat(scalar("SELECT count(*) FROM paceon_worker.report_outbox")).isEqualTo("4");
        assertThat(scalar("SELECT count(*) FROM paceon_worker.test_analysis")).isEqualTo("0");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
    }

    @Test void missingProfileResumesFromExistingServiceInputAndInvalidReasonsReachTheView() throws Exception {
        sql("UPDATE public.users SET profile_completed=false WHERE id=7");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT last_status FROM paceon_worker.analysis_checkpoints WHERE user_id=7")).isEqualTo("WAITING_PROFILE");
        assertThat(scalar("SELECT count(*) FROM public.runner_state_current")).isEqualTo("0");
        sql("UPDATE public.users SET profile_completed=true WHERE id=7");
        sql("UPDATE paceon_worker.analysis_inputs SET context_json=jsonb_set(context_json,'{effort_start_s,102}','2000') WHERE user_id=7");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        String runId = fixture.path("runs").get(1).path("run_id").asText();
        assertThat(ServiceInputs.JSON.readTree(scalar("SELECT test_status::text FROM paceon_worker.test_analysis WHERE user_id=7"))
                .path("invalid_test_reasons").path(runId).asText()).isEqualTo("TEST_EFFORT_INCOMPLETE");
        sql("UPDATE paceon_worker.analysis_inputs SET context_json=jsonb_set(context_json,'{effort_start_s,102}','600') WHERE user_id=7");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT state_json->>'initialization_status' FROM public.runner_state_current WHERE user_id=7")).isEqualTo("READY");
        assertThat(scalar("SELECT test_status->'invalid_test_reasons' FROM paceon_worker.test_analysis WHERE user_id=7")).isEqualTo("{}");
    }

    @Test void apiCalculatedPrescriptionRegistersImmutablyAndReleasesWaitingAnalysis() throws Exception {
        sql("UPDATE paceon_worker.analysis_inputs SET context_json=context_json - 'prescriptions' WHERE user_id=7");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT status FROM public.run_sessions WHERE id=104")).isEqualTo("PROCESSING");
        ObjectNode request = ServiceInputs.JSON.createObjectNode().put("request_id", UUID.randomUUID().toString())
                .put("user_id", 7).put("requested_zone", "Z2").put("available_min", 25);
        request.putObject("profile").put("birth_year", 1994).put("height_cm", 175).put("weight_kg", 70).put("heart_rate_consent", true);
        request.set("runner_state", ServiceInputs.JSON.readTree(scalar("SELECT state_json::text FROM public.runner_state_current WHERE user_id=7")));
        var response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(modelOrigin.resolve("/internal/model/prescriptions/build"))
                .header("Content-Type", "application/json").header("Authorization", "Bearer " + TEST_TOKEN)
                .POST(HttpRequest.BodyPublishers.ofString(request.toString())).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode context = ServiceInputs.JSON.readTree(response.body()).path("data").path("model_context");
        try (var c = connections.open()) {
            ServicePipeline.execute(c, "SELECT paceon_worker.register_prescription_context(7,501,'2026-09-08T07:00:00+09:00',?::jsonb)", context.toString());
            ServicePipeline.execute(c, "SELECT paceon_worker.register_prescription_context(7,501,'2026-09-08T07:00:00+09:00',?::jsonb)", context.toString());
            ObjectNode changed = context.deepCopy(); changed.put("available_min", 26);
            assertThatThrownBy(() -> ServicePipeline.execute(c,
                    "SELECT paceon_worker.register_prescription_context(7,501,'2026-09-08T07:00:00+09:00',?::jsonb)", changed.toString()))
                    .isInstanceOf(SQLException.class).hasMessageContaining("immutable");
            assertThatThrownBy(() -> ServicePipeline.execute(c,
                    "SELECT paceon_worker.register_prescription_context(7,999,'2026-09-08T07:00:00+09:00',?::jsonb)", context.toString()))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ownership");
        }
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT status FROM public.run_sessions WHERE id=104")).isEqualTo("COMPLETED");
        assertThat(pipeline.process(7)).isEqualTo("UNCHANGED");
    }

    @Test void analysisViewsExposeTestDecisionsAndOnlyDailyRankingScores() throws Exception {
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT test_status->>'initialization_status' FROM paceon_worker.test_analysis WHERE user_id=7")).isEqualTo("READY");
        assertThat(scalar("SELECT count(*) FROM paceon_worker.ranking_inputs")).isEqualTo("4");
        assertThat(scalar("SELECT count(*) FROM paceon_worker.ranking_inputs WHERE ranking->>'eligible'='true'")).isEqualTo("1");
        String distance = scalar("SELECT distance_m::text FROM paceon_worker.weekly_ranking_scores WHERE user_id=7");
        assertThat(Long.parseLong(distance)).isBetween(3500L, 3700L);
        assertThat(scalar("SELECT best_1km_pace_s::text FROM paceon_worker.weekly_ranking_scores WHERE user_id=7")).isEqualTo("417");
        assertThat(pipeline.process(7)).isEqualTo("UNCHANGED");
        assertThat(scalar("SELECT distance_m::text FROM paceon_worker.weekly_ranking_scores WHERE user_id=7")).isEqualTo(distance);
        sql("UPDATE public.users SET consent_granted=false WHERE id=7");
        assertThat(scalar("SELECT count(*) FROM paceon_worker.ranking_inputs")).isEqualTo("0");
        assertThat(scalar("SELECT count(*) FROM paceon_worker.test_analysis")).isEqualTo("0");
    }

    @Test void initialTestsProgressInOrderWithoutScreeningAndUnlockDailyAnalysis() throws Exception {
        assertThat(scalar("SELECT jsonb_exists(context_json,'parq_positive') FROM paceon_worker.analysis_inputs WHERE user_id=7")).isEqualTo("f");
        sql("UPDATE public.run_sessions SET status='CREATED' WHERE id>101");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT test_status->>'next_run_type' FROM paceon_worker.test_analysis WHERE user_id=7")).isEqualTo("TEST_6MIN");
        assertThat(scalar("SELECT count(*) FROM public.runner_state_current")).isEqualTo("0");
        assertThat(scalar("SELECT count(*) FROM public.run_results")).isEqualTo("1");

        sql("UPDATE public.run_sessions SET status='ENDED' WHERE id=102");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT test_status->>'next_run_type' FROM paceon_worker.test_analysis WHERE user_id=7")).isEqualTo("TEST_12MIN");
        assertThat(scalar("SELECT count(*) FROM public.runner_state_current")).isEqualTo("0");

        sql("UPDATE public.run_sessions SET status='ENDED' WHERE id=103");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT test_status->>'initialization_status' FROM paceon_worker.test_analysis WHERE user_id=7")).isEqualTo("READY");
        assertThat(scalar("SELECT test_status->>'next_run_type' FROM paceon_worker.test_analysis WHERE user_id=7")).isNull();
        assertThat(scalar("SELECT count(*) FROM public.runner_state_current")).isEqualTo("1");

        sql("UPDATE public.run_sessions SET status='ENDED' WHERE id=104");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT count(*) FROM public.run_sessions WHERE status='COMPLETED'")).isEqualTo("4");
        assertThat(scalar("SELECT count(*) FROM public.run_results")).isEqualTo("4");
        assertThat(scalar("SELECT count(*) FROM paceon_worker.ranking_inputs WHERE ranking->>'eligible'='true'")).isEqualTo("1");
        assertThat(pipeline.process(7)).isEqualTo("UNCHANGED");
    }

    @Test void retiredScreeningCannotBypassTestsOrBlockReplay() throws Exception {
        sql("UPDATE paceon_worker.analysis_inputs SET context_json=context_json || '{\"parq_positive\":true}'::jsonb WHERE user_id=7");
        sql("UPDATE public.run_sessions SET status='CREATED' WHERE id>101");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT count(*) FROM public.runner_state_current")).isEqualTo("0");
        assertThat(scalar("SELECT test_status->>'next_run_type' FROM paceon_worker.test_analysis WHERE user_id=7")).isEqualTo("TEST_6MIN");
        sql("UPDATE public.run_sessions SET status='ENDED' WHERE id>101");
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT state_json->>'initialization_status' FROM public.runner_state_current WHERE user_id=7")).isEqualTo("READY");
        assertThat(scalar("SELECT state_json->'flags' @> '[\"parq_positive\"]'::jsonb FROM public.runner_state_current WHERE user_id=7")).isEqualTo("f");
        sql("UPDATE paceon_worker.analysis_inputs SET context_json=context_json - 'parq_positive' WHERE user_id=7");
        assertThat(pipeline.process(7)).isEqualTo("UNCHANGED");
    }

    @Test void archivedBodiesUseOnlyVerifiedCommittedBatches() throws Exception {
        sql("UPDATE public.run_chunks SET body=NULL WHERE run_session_id=101");
        assertThat(pipeline.process(7)).isEqualTo("WAITING_ARCHIVE_CONFIGURATION");
        var source = new HdfsRawRunInputSource(new LocalLakeStore(temporary.resolve("lake")));
        var worker = new ServicePipeline(connections, new ServiceInputs(540,"service-source-v1",source), model);
        assertThat(worker.process(7)).isEqualTo("COMMITTED");
        assertThat(scalar("SELECT count(*) FROM public.run_results")).isEqualTo("4");
    }

    @Test void recentAnalysisFailureWaitsForRetryBackoff() throws Exception {
        sql("INSERT INTO paceon_worker.analysis_checkpoints(user_id,last_status,checked_at) "
                + "VALUES (7,'RETRY_ANALYSIS_ERROR',now())");
        assertThat(pipeline.candidates(20, Duration.ofSeconds(30))).doesNotContain(7);
        sql("UPDATE paceon_worker.analysis_checkpoints SET checked_at=now()-interval '31 seconds' WHERE user_id=7");
        assertThat(pipeline.candidates(20, Duration.ofSeconds(30))).contains(7);
    }

    @Test void failedAnalysisRetriesEvenWhenItsInputFingerprintIsUnchanged() throws Exception {
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        String fingerprint = scalar("SELECT input_fingerprint FROM paceon_worker.analysis_checkpoints WHERE user_id=7");
        sql("UPDATE paceon_worker.analysis_checkpoints SET last_status='RETRY_ANALYSIS_ERROR'");
        AtomicInteger analysisCount = new AtomicInteger();
        ServicePipeline.Model counting = new ServicePipeline.Model() {
            public JsonNode info() throws IOException { return model.info(); }

            public JsonNode analyze(JsonNode request) throws IOException {
                analysisCount.incrementAndGet();
                return model.analyze(request);
            }
        };

        assertThat(pipeline(counting).process(7)).isEqualTo("COMMITTED");
        assertThat(analysisCount).hasValue(1);
        assertThat(scalar("SELECT input_fingerprint FROM paceon_worker.analysis_checkpoints WHERE user_id=7"))
                .isEqualTo(fingerprint);
        assertThat(scalar("SELECT last_status FROM paceon_worker.analysis_checkpoints WHERE user_id=7"))
                .isEqualTo("READY");
    }

    @Test void committedOutboxPublishesTheExistingReadyContractToRealKafka() throws Exception {
        assertThat(pipeline.process(7)).isEqualTo("COMMITTED");
        String topic = "paceon.dev.worker-only-test.run.report.ready";
        var broker = new org.springframework.kafka.test.EmbeddedKafkaKraftBroker(1, 1, topic);
        broker.afterPropertiesSet();
        var environment = new org.springframework.mock.env.MockEnvironment()
                .withProperty("PACEON_WORKER_KAFKA_BOOTSTRAP", broker.getBrokersAsString())
                .withProperty("PACEON_WORKER_REPORT_TOPIC", topic);
        var config = new ServiceWorkerConfiguration();
        try (var producer = config.serviceReportProducer(environment);
             var consumer = new org.apache.kafka.clients.consumer.KafkaConsumer<String,String>(Map.of(
                     "bootstrap.servers", broker.getBrokersAsString(), "group.id", "paceon-worker-test-" + UUID.randomUUID(),
                     "key.deserializer", "org.apache.kafka.common.serialization.StringDeserializer",
                     "value.deserializer", "org.apache.kafka.common.serialization.StringDeserializer",
                     "auto.offset.reset", "earliest", "enable.auto.commit", "false"))) {
            consumer.subscribe(List.of(topic));
            assertThat(config.serviceOutbox(connections, producer, environment).drain(10)).isEqualTo(4);
            List<org.apache.kafka.clients.consumer.ConsumerRecord<String,String>> records = new ArrayList<>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (records.size() < 4 && System.nanoTime() < deadline) consumer.poll(java.time.Duration.ofMillis(200)).forEach(records::add);
            assertThat(records).hasSize(4);
            for (var record : records) {
                JsonNode payload = WorkerJson.read(record.value().getBytes(StandardCharsets.UTF_8));
                assertThat(record.key()).isEqualTo(payload.path("run_id").asText());
                assertThat(payload.path("report_status").asText()).isEqualTo("READY");
                assertThat(payload.path("run_session_id").asLong()).isBetween(101L,104L);
                assertThat(new String(record.headers().lastHeader("schema_version").value(), StandardCharsets.UTF_8)).isEqualTo("1");
                assertThat(UUID.fromString(new String(record.headers().lastHeader("event_id").value(), StandardCharsets.UTF_8))).isNotNull();
            }
        } finally { broker.destroy(); }
    }

    private ServicePipeline pipeline(ServicePipeline.Model client) { return new ServicePipeline(connections, new ServiceInputs(540, "service-source-v1", null), client); }
    @FunctionalInterface interface Change { void run() throws Exception; }
    private ServicePipeline.Model afterModel(Change change) {
        return new ServicePipeline.Model() {
            public JsonNode info() throws IOException { return model.info(); }
            public JsonNode analyze(JsonNode request) throws IOException {
                JsonNode result = model.analyze(request);
                try { change.run(); } catch (Exception e) { throw new IOException(e); }
                return result;
            }
        };
    }
    private void sql(String query) throws SQLException { try (var c = connections.open()) { ServicePipeline.execute(c, query); } }
    private String scalar(String query) throws SQLException { try (var c = connections.open()) { return ServicePipeline.scalar(c, query); } }
    private void executeResource(Connection c, String name) throws Exception {
        String content;
        try (var input = getClass().getResourceAsStream(name)) { content = new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8); }
        try (var sql = c.createStatement()) { sql.execute(content); }
    }
    private ProcessBuilder python(String... arguments) {
        List<String> command = new ArrayList<>(); command.add(System.getenv("PACEON_TEST_PYTHON")); command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command);
        Path repo = Path.of("../..").toAbsolutePath().normalize();
        builder.environment().put("PYTHONPATH", String.join(java.io.File.pathSeparator,
                repo.resolve("data/model-service").toString(), repo.resolve("data/pipeline-common").toString(),
                repo.resolve("data/hadoop").toString(), repo.resolve("data/running-model/src").toString()));
        builder.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        builder.environment().put("PACEON_MODEL_SERVICE_TOKEN", TEST_TOKEN);
        return builder;
    }
}
