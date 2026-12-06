package com.isixs.paceon.api.report.service;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;

@Component
public class RunListCursorCodec {

    private static final String VERSION = "v1";
    private static final int MAX_CURSOR_LENGTH = 256;

    String encode(RunListCursor cursor) {
        String value = String.join(
                "|",
                VERSION,
                Long.toString(cursor.startedAt().getEpochSecond()),
                Integer.toString(cursor.startedAt().getNano()),
                Long.toString(cursor.runSessionId())
        );
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    RunListCursor decode(String encoded) {
        if (encoded == null || encoded.isBlank() || encoded.length() > MAX_CURSOR_LENGTH) {
            throw new IllegalArgumentException("invalid cursor");
        }

        try {
            String value = new String(
                    Base64.getUrlDecoder().decode(encoded),
                    StandardCharsets.UTF_8
            );
            String[] parts = value.split("\\|", -1);
            if (parts.length != 4 || !VERSION.equals(parts[0])) {
                throw new IllegalArgumentException("invalid cursor");
            }

            long epochSecond = Long.parseLong(parts[1]);
            int nano = Integer.parseInt(parts[2]);
            long runSessionId = Long.parseLong(parts[3]);
            if (nano < 0 || nano > 999_999_999) {
                throw new IllegalArgumentException("invalid cursor");
            }
            return new RunListCursor(Instant.ofEpochSecond(epochSecond, nano), runSessionId);
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw new IllegalArgumentException("invalid cursor", exception);
        }
    }
}
