package com.isixs.paceon.api.prescription.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.isixs.paceon.domain.prescription.type.Zone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrescriptionModelClientTest {

    private static final String TOKEN = "a-secure-service-token-with-32-characters";
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void authenticatesAndDecodesCanonicalPlan() {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        server.createContext("/internal/model/prescriptions/build", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, successBody());
        });

        PrescriptionModelPlan result = client().build(request());

        assertThat(authorization.get()).isEqualTo("Bearer " + TOKEN);
        assertThat(requestBody.get()).contains("\"requested_zone\":\"Z2\"");
        assertThat(result.builtZone()).isEqualTo(Zone.Z2);
        assertThat(result.segments()).hasSize(1);
        assertThat(result.modelContext().path("user_id").asText()).isEqualTo("42");
    }

    @Test
    void keepsKnownModelErrorCode() {
        server.createContext("/internal/model/prescriptions/build", exchange -> respond(
                exchange,
                422,
                """
                        {"error":{"code":"RUNNER_STATE_NOT_READY","message":"missing"},"trace_id":"trace"}
                        """
        ));

        assertThatThrownBy(() -> client().build(request()))
                .isInstanceOfSatisfying(PrescriptionModelException.class, exception -> {
                    assertThat(exception.status()).isEqualTo(422);
                    assertThat(exception.code()).isEqualTo("RUNNER_STATE_NOT_READY");
                });
    }

    @Test
    void rejectsSuccessWithoutModelContext() {
        server.createContext("/internal/model/prescriptions/build", exchange -> respond(
                exchange,
                200,
                """
                        {"data":{"requested_zone":"Z2","built_zone":"Z2","available_min":40,
                        "target_distance_m":6200,"capped":false,"flags":[],"segments":[
                        {"segment_no":0,"segment_type":"JOG","duration_s":2400,
                        "target_pace_sec_per_km":387,"target_hr_bpm":145}]}}
                        """
        ));

        assertThatThrownBy(() -> client().build(request()))
                .isInstanceOfSatisfying(PrescriptionModelException.class,
                        exception -> assertThat(exception.code()).isEqualTo("MODEL_INVALID_RESPONSE"));
    }

    private PrescriptionModelClient client() {
        return new PrescriptionModelClient(
                new PrescriptionModelProperties(
                        baseUrl,
                        TOKEN,
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(5)
                ),
                new ObjectMapper().findAndRegisterModules()
        );
    }

    private PrescriptionModelRequest request() {
        return new PrescriptionModelRequest(
                UUID.randomUUID(),
                42,
                Zone.Z2,
                40,
                new PrescriptionModelRequest.Profile(
                        (short) 2000,
                        new java.math.BigDecimal("170.0"),
                        new java.math.BigDecimal("65.0"),
                        true
                ),
                Map.of(
                        "vdot", 42.5,
                        "hrmax", 190,
                        "longest_30d_km", 10.0,
                        "weekly_km_prev", 20.0,
                        "weekly_km_cur", 8.0,
                        "confidence", "medium"
                )
        );
    }

    private String successBody() {
        return """
                {"data":{"requested_zone":"Z2","built_zone":"Z2","available_min":40,
                "target_distance_m":6200,"capped":false,"flags":[],"segments":[
                {"segment_no":0,"segment_type":"JOG","duration_s":2400,
                "target_pace_sec_per_km":387,"target_hr_bpm":145}],"model_context":{
                "user_id":"42","requested_zone":"Z2","zone":"Z2","available_min":40,
                "total_min":40.0,"dist_km":6.2,"avg_pace_sec_km":387.0,"capped":false,
                "flags":[],"confidence":"medium","algo_version":"test","config_hash":"hash",
                "segments":[],"state_snapshot":{}}}}
                """;
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
