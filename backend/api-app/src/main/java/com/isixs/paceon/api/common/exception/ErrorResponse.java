package com.isixs.paceon.api.common.exception;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

public record ErrorResponse(ErrorBody error, @JsonProperty("trace_id") String traceId) {
    public static ErrorResponse of(ErrorCode code, String traceId) {
        return new ErrorResponse(new ErrorBody(code.name(), code.message(), null), traceId);
    }
    public record ErrorBody(String code, String message,
                            @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, Object> details) {}
}