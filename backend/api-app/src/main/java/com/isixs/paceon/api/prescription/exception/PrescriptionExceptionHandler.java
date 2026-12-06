package com.isixs.paceon.api.prescription.exception;

import com.isixs.paceon.api.prescription.controller.PrescriptionController;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = PrescriptionController.class)
public class PrescriptionExceptionHandler {

    @ExceptionHandler(PrescriptionApiException.class)
    ResponseEntity<PrescriptionErrorResponse> api(PrescriptionApiException exception) {
        return ResponseEntity.status(exception.status())
                .body(error(exception.code(), exception.getMessage(), null));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<PrescriptionErrorResponse> validation(MethodArgumentNotValidException exception) {
        Map<String, Object> details = new LinkedHashMap<>();
        exception.getBindingResult().getFieldErrors().forEach(fieldError ->
                details.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage())
        );
        return ResponseEntity.badRequest()
                .body(error("INVALID_REQUEST", "요청 값을 확인해 주세요.", details));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<PrescriptionErrorResponse> unreadable() {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(error("INVALID_REQUEST", "요청 JSON 형식 또는 값을 확인해 주세요.", null));
    }

    private PrescriptionErrorResponse error(
            String code,
            String message,
            Map<String, Object> details
    ) {
        return new PrescriptionErrorResponse(
                new PrescriptionErrorResponse.ErrorBody(code, message, details),
                traceId()
        );
    }

    private String traceId() {
        String traceId = MDC.get("traceId");
        return traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId;
    }
}
