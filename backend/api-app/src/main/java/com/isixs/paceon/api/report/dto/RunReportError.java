package com.isixs.paceon.api.report.dto;

import java.util.Objects;

public record RunReportError(
        String code,
        String message
) {
    public RunReportError {
        Objects.requireNonNull(code);
        Objects.requireNonNull(message);
    }

    public static RunReportError analysisFailed() {
        return new RunReportError(
                "RUN_REPORT_FAILED",
                "러닝 분석에 실패했습니다. 잠시 후 다시 확인해 주세요."
        );
    }
}
