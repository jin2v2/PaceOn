package com.isixs.paceon.api.running.exception;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

public record RunErrorResponse(
        ErrorBody error,
        @JsonProperty("trace_id") String traceId
) {
    public record ErrorBody(
            String code,
            String message,
            Map<String, Object> details
    ) {
    }
}
