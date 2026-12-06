package com.isixs.paceon.api.prescription.exception;

import com.isixs.paceon.api.prescription.client.PrescriptionModelException;
import org.springframework.http.HttpStatus;

import java.util.Set;

public class PrescriptionApiException extends RuntimeException {

    private static final Set<String> BAD_REQUEST_MODEL_CODES = Set.of(
            "INVALID_MODEL_INPUT",
            "STATE_OWNER_MISMATCH"
    );
    private static final Set<String> UNPROCESSABLE_MODEL_CODES = Set.of(
            "RUNNER_STATE_NOT_READY",
            "HEART_RATE_CONSENT_REQUIRED",
            "PRESCRIPTION_UNAVAILABLE"
    );

    private final HttpStatus status;
    private final String code;

    public PrescriptionApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    public static PrescriptionApiException invalidRequest(String message) {
        return new PrescriptionApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }

    public static PrescriptionApiException profileIncomplete() {
        return new PrescriptionApiException(
                HttpStatus.CONFLICT,
                "PROFILE_INCOMPLETE",
                "프로필 설정을 먼저 완료해 주세요."
        );
    }

    public static PrescriptionApiException heartRateConsentRequired() {
        return new PrescriptionApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "HEART_RATE_CONSENT_REQUIRED",
                "심박 데이터 활용 동의가 필요합니다."
        );
    }

    public static PrescriptionApiException runnerStateNotReady() {
        return new PrescriptionApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "RUNNER_STATE_NOT_READY",
                "러너 상태가 처방을 생성할 준비가 되지 않았습니다."
        );
    }

    public static PrescriptionApiException idempotencyConflict() {
        return new PrescriptionApiException(
                HttpStatus.CONFLICT,
                "IDEMPOTENCY_KEY_CONFLICT",
                "같은 Idempotency-Key로 다른 요청이 이미 처리되었습니다."
        );
    }

    public static PrescriptionApiException prescriptionNotFound() {
        return new PrescriptionApiException(
                HttpStatus.NOT_FOUND,
                "PRESCRIPTION_NOT_FOUND",
                "처방을 찾을 수 없습니다."
        );
    }

    public static PrescriptionApiException inconsistentStoredPrescription() {
        return new PrescriptionApiException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "PRESCRIPTION_DATA_INCONSISTENT",
                "저장된 처방 정보를 확인할 수 없습니다."
        );
    }

    public static PrescriptionApiException fromModel(PrescriptionModelException exception) {
        if (exception.status() == 400 && BAD_REQUEST_MODEL_CODES.contains(exception.code())) {
            return new PrescriptionApiException(
                    HttpStatus.BAD_REQUEST,
                    exception.code(),
                    "처방 계산 입력을 확인해 주세요."
            );
        }
        if (exception.status() == 422 && UNPROCESSABLE_MODEL_CODES.contains(exception.code())) {
            return switch (exception.code()) {
                case "RUNNER_STATE_NOT_READY" -> runnerStateNotReady();
                case "HEART_RATE_CONSENT_REQUIRED" -> heartRateConsentRequired();
                default -> new PrescriptionApiException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "PRESCRIPTION_UNAVAILABLE",
                        "현재 상태로 유효한 처방을 생성할 수 없습니다."
                );
            };
        }
        PrescriptionApiException mapped = new PrescriptionApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "MODEL_UNAVAILABLE",
                "처방 모델 서비스를 일시적으로 사용할 수 없습니다."
        );
        mapped.initCause(exception);
        return mapped;
    }
}
