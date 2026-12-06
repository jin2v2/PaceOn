package com.isixs.paceon.api.running.exception;

import com.isixs.paceon.api.badge.controller.RunBadgeController;
import com.isixs.paceon.api.report.controller.RunReportController;
import com.isixs.paceon.api.report.controller.WeeklyReportController;
import com.isixs.paceon.api.running.controller.RunController;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {
        RunController.class,
        RunBadgeController.class,
        RunReportController.class,
        WeeklyReportController.class
})
public class RunExceptionHandler {

    @ExceptionHandler(RunApiException.class)
    public ResponseEntity<RunErrorResponse> handleRunApiException(RunApiException exception) {
        return ResponseEntity
                .status(exception.getStatus())
                .body(error(exception.getCode(), exception.getMessage(), null));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<RunErrorResponse> handleValidation(MethodArgumentNotValidException exception) {
        Map<String, Object> details = new LinkedHashMap<>();
        exception.getBindingResult().getFieldErrors().forEach(fieldError ->
                details.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage())
        );

        return ResponseEntity
                .badRequest()
                .body(error("INVALID_REQUEST", "요청 값을 확인해 주세요.", details));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<RunErrorResponse> handleUnreadableMessage() {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(error("INVALID_REQUEST", "요청 JSON 형식 또는 값을 확인해 주세요.", null));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<RunErrorResponse> handleTypeMismatch() {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(error("INVALID_REQUEST", "요청 값을 확인해 주세요.", null));
    }

    private RunErrorResponse error(
            String code,
            String message,
            Map<String, Object> details
    ) {
        return new RunErrorResponse(
                new RunErrorResponse.ErrorBody(code, message, details),
                resolveTraceId()
        );
    }

    private String resolveTraceId() {
        String traceId = MDC.get("traceId");
        if (traceId != null && !traceId.isBlank()) {
            return traceId;
        }

        return UUID.randomUUID().toString();
    }
}
