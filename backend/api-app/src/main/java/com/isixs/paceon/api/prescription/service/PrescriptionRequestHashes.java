package com.isixs.paceon.api.prescription.service;

import com.isixs.paceon.api.prescription.dto.PrescriptionCreateRequest;
import com.isixs.paceon.api.prescription.exception.PrescriptionApiException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

record PrescriptionRequestHashes(String keyHash, String fingerprint) {

    static PrescriptionRequestHashes from(
            Integer userId,
            String idempotencyKey,
            PrescriptionCreateRequest request
    ) {
        if (idempotencyKey == null) {
            return new PrescriptionRequestHashes(null, null);
        }
        if (idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
            throw PrescriptionApiException.invalidRequest(
                    "Idempotency-Key는 1자 이상 64자 이하여야 합니다."
            );
        }
        String fingerprintSource = userId
                + "\n" + request.requestedZone().name()
                + "\n" + request.availableMin();
        return new PrescriptionRequestHashes(
                sha256(idempotencyKey),
                sha256(fingerprintSource)
        );
    }

    boolean present() {
        return keyHash != null;
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
