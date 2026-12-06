package com.isixs.paceon.api.running.exception;

import org.springframework.http.HttpStatus;

public class RunApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public RunApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public static RunApiException duplicateRunId() {
        return new RunApiException(
                HttpStatus.CONFLICT,
                "RUN_ID_DUPLICATE",
                "이미 등록된 러닝 ID입니다."
        );
    }

    public static RunApiException prescriptionRequired() {
        return new RunApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "PRESCRIPTION_REQUIRED",
                "DAILY 러닝에는 처방 ID가 필요합니다."
        );
    }

    public static RunApiException prescriptionNotAllowed() {
        return new RunApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "PRESCRIPTION_NOT_ALLOWED",
                "테스트 러닝에는 처방 ID를 지정할 수 없습니다."
        );
    }

    public static RunApiException prescriptionNotFound() {
        return new RunApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "PRESCRIPTION_NOT_FOUND",
                "처방을 찾을 수 없습니다."
        );
    }

    public static RunApiException prescriptionForbidden() {
        return new RunApiException(
                HttpStatus.FORBIDDEN,
                "PRESCRIPTION_FORBIDDEN",
                "다른 사용자의 처방은 사용할 수 없습니다."
        );
    }

    public static RunApiException prescriptionAlreadyUsed() {
        return new RunApiException(
                HttpStatus.CONFLICT,
                "PRESCRIPTION_ALREADY_USED",
                "이미 러닝에 사용된 처방입니다."
        );
    }

    public static RunApiException invalidTestSequence() {
        return new RunApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "TEST_SEQUENCE_INVALID",
                "선행 테스트가 완료되지 않았습니다."
        );
    }

    public static RunApiException invalidBatch(String message) {
        return new RunApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST",
                message
        );
    }

    public static RunApiException invalidRequest(String message) {
        return new RunApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST",
                message
        );
    }

    public static RunApiException runNotFound() {
        return new RunApiException(
                HttpStatus.NOT_FOUND,
                "RUN_NOT_FOUND",
                "러닝 세션을 찾을 수 없습니다."
        );
    }

    public static RunApiException batchConflict() {
        return new RunApiException(
                HttpStatus.CONFLICT,
                "BATCH_CONFLICT",
                "같은 배치 ID로 다른 원문이 이미 저장되어 있습니다."
        );
    }

    public static RunApiException sampleConflict() {
        return new RunApiException(
                HttpStatus.CONFLICT,
                "SAMPLE_CONFLICT",
                "같은 순번으로 다른 샘플이 이미 저장되어 있습니다."
        );
    }

    public static RunApiException transferStateInconsistent() {
        return new RunApiException(
                HttpStatus.CONFLICT,
                "TRANSFER_STATE_INCONSISTENT",
                "러닝 전송 상태 데이터가 일관되지 않습니다."
        );
    }

    public static RunApiException rpeConflict() {
        return new RunApiException(
                HttpStatus.CONFLICT,
                "RPE_CONFLICT",
                "이미 다른 체감 강도가 저장되어 있습니다."
        );
    }

    public static RunApiException streamEndConflict() {
        return new RunApiException(
                HttpStatus.CONFLICT,
                "STREAM_END_CONFLICT",
                "이미 다른 종료 선언이 저장되어 있습니다."
        );
    }

    public static RunApiException idempotencyConflict() {
        return new RunApiException(
                HttpStatus.CONFLICT,
                "IDEMPOTENCY_KEY_CONFLICT",
                "같은 Idempotency-Key로 다른 요청이 이미 처리되었습니다."
        );
    }

    public static RunApiException idempotencyUnavailable(Throwable cause) {
        RunApiException exception = new RunApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "IDEMPOTENCY_STORAGE_UNAVAILABLE",
                "요청 중복 확인 저장소를 사용할 수 없습니다."
        );
        exception.initCause(cause);
        return exception;
    }

    public static RunApiException reprocessUnavailable(Throwable cause) {
        RunApiException exception = new RunApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "REPROCESS_UNAVAILABLE",
                "RPE는 저장되었지만 러닝 재처리 요청을 예약하지 못했습니다. 같은 RPE 값으로 다시 시도해 주세요."
        );
        exception.initCause(cause);
        return exception;
    }

    public static RunApiException runEndedUnavailable(Throwable cause) {
        RunApiException exception = new RunApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "RUN_ENDED_UNAVAILABLE",
                "러닝 종료 정보는 저장되었지만 분석 요청을 예약하지 못했습니다. 같은 요청으로 다시 시도해 주세요."
        );
        exception.initCause(cause);
        return exception;
    }

    public static RunApiException runRawUnavailable(Throwable cause) {
        RunApiException exception = new RunApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "RUN_RAW_UNAVAILABLE",
                "러닝 배치는 저장되었지만 원본 수집 이벤트를 전송하지 못했습니다. 같은 배치를 다시 시도해 주세요."
        );
        exception.initCause(cause);
        return exception;
    }
}
