package com.isixs.paceon.api.prescription.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;

@Component
public class PrescriptionModelProperties {

    private static final String BUILD_PATH = "/internal/model/prescriptions/build";

    private final String baseUrl;
    private final String serviceToken;
    private final Duration connectTimeout;
    private final Duration readTimeout;

    public PrescriptionModelProperties(
            @Value("${paceon.prescription.model.base-url:}") String baseUrl,
            @Value("${paceon.prescription.model.service-token:}") String serviceToken,
            @Value("${paceon.prescription.model.connect-timeout:1s}") Duration connectTimeout,
            @Value("${paceon.prescription.model.read-timeout:5s}") Duration readTimeout
    ) {
        if (connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()) {
            throw new IllegalArgumentException("Model connect timeout must be positive");
        }
        if (readTimeout == null || readTimeout.isZero() || readTimeout.isNegative()) {
            throw new IllegalArgumentException("Model read timeout must be positive");
        }
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.serviceToken = serviceToken == null ? "" : serviceToken.trim();
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
    }

    public boolean configured() {
        return !baseUrl.isBlank() && !serviceToken.isBlank();
    }

    public URI buildEndpoint() {
        if (!configured()) {
            throw new IllegalStateException("Prescription model service is not configured");
        }
        String root = baseUrl;
        while (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        return URI.create(root + BUILD_PATH);
    }

    public String serviceToken() { return serviceToken; }
    public Duration connectTimeout() { return connectTimeout; }
    public Duration readTimeout() { return readTimeout; }
}
