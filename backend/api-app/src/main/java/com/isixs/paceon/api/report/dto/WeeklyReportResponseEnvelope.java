package com.isixs.paceon.api.report.dto;

import java.util.Objects;

public record WeeklyReportResponseEnvelope(WeeklyReportData data) {
    public WeeklyReportResponseEnvelope {
        Objects.requireNonNull(data);
    }
}
