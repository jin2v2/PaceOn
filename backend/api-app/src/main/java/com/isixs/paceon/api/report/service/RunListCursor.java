package com.isixs.paceon.api.report.service;

import java.time.Instant;
import java.util.Objects;

record RunListCursor(Instant startedAt, long runSessionId) {
    RunListCursor {
        Objects.requireNonNull(startedAt);
        if (runSessionId < 1) {
            throw new IllegalArgumentException("runSessionId must be positive");
        }
    }
}
