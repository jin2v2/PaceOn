package com.isixs.paceon.api.prescription.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

@Component
public class PrescriptionModelClient {

    private final PrescriptionModelProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public PrescriptionModelClient(
            PrescriptionModelProperties properties,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public PrescriptionModelPlan build(PrescriptionModelRequest request) {
        if (!properties.configured()) {
            throw new PrescriptionModelException(
                    503,
                    "MODEL_SERVICE_NOT_CONFIGURED",
                    "처방 모델 서비스가 설정되지 않았습니다."
            );
        }

        try {
            HttpRequest httpRequest = HttpRequest.newBuilder(properties.buildEndpoint())
                    .timeout(properties.readTimeout())
                    .header("Authorization", "Bearer " + properties.serviceToken())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(request)))
                    .build();
            HttpResponse<String> response = httpClient.send(
                    httpRequest,
                    HttpResponse.BodyHandlers.ofString()
            );

            if (response.statusCode() == 200) {
                return decodeSuccess(response.body());
            }
            throw decodeError(response.statusCode(), response.body());
        } catch (PrescriptionModelException exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable(exception);
        } catch (IOException | IllegalArgumentException exception) {
            throw unavailable(exception);
        }
    }

    private PrescriptionModelPlan decodeSuccess(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode data = root.path("data");
            if (!data.isObject()) {
                throw new IllegalArgumentException("data must be an object");
            }
            return objectMapper.treeToValue(data, PrescriptionModelPlan.class);
        } catch (Exception exception) {
            throw new PrescriptionModelException(
                    503,
                    "MODEL_INVALID_RESPONSE",
                    "처방 모델 응답을 확인할 수 없습니다.",
                    exception
            );
        }
    }

    private PrescriptionModelException decodeError(int status, String body) {
        try {
            JsonNode error = objectMapper.readTree(body).path("error");
            String code = error.path("code").asText("");
            String message = error.path("message").asText("");
            if (!code.isBlank()) {
                return new PrescriptionModelException(status, code, message);
            }
        } catch (Exception ignored) {
            // Malformed model errors are mapped to a stable public 503 response below.
        }
        return new PrescriptionModelException(
                status,
                "MODEL_UNAVAILABLE",
                "처방 모델 서비스를 사용할 수 없습니다."
        );
    }

    private PrescriptionModelException unavailable(Throwable cause) {
        return new PrescriptionModelException(
                503,
                "MODEL_UNAVAILABLE",
                "처방 모델 서비스를 사용할 수 없습니다.",
                cause
        );
    }
}
