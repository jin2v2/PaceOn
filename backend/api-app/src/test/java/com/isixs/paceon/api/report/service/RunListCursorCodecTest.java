package com.isixs.paceon.api.report.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunListCursorCodecTest {

    private final RunListCursorCodec codec = new RunListCursorCodec();

    @Test
    void roundTripsCursorWithoutLosingNanoseconds() {
        RunListCursor cursor = new RunListCursor(
                Instant.parse("2026-09-19T07:30:00.123456Z"),
                9001L
        );

        assertThat(codec.decode(codec.encode(cursor))).isEqualTo(cursor);
    }

    @Test
    void rejectsBlankMalformedAndUnsupportedCursors() {
        assertThatThrownBy(() -> codec.decode(""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.decode("not-base64***"))
                .isInstanceOf(IllegalArgumentException.class);

        String unsupported = java.util.Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString("v2|0|0|1".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> codec.decode(unsupported))
                .isInstanceOf(IllegalArgumentException.class);

        String invalidNano = java.util.Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString("v1|0|1000000000|1".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> codec.decode(invalidNano))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
