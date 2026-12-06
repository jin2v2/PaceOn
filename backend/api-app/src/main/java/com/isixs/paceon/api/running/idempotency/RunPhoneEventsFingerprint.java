package com.isixs.paceon.api.running.idempotency;

import com.isixs.paceon.api.running.dto.PhoneEventRequest;
import com.isixs.paceon.api.running.dto.RunPhoneEventsRequest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class RunPhoneEventsFingerprint {

    private RunPhoneEventsFingerprint() {
    }

    public static String calculate(RunPhoneEventsRequest request) {
        MessageDigest digest = sha256();
        for (PhoneEventRequest event : request.events()) {
            update(digest, event.occurredAtMs().toString());
            update(digest, event.eventType().name());
            update(digest, event.segmentNo() == null ? "null" : event.segmentNo().toString());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void update(MessageDigest digest, String value) {
        digest.update(value.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
