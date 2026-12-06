package com.isixs.paceon.api.report.dto;

import java.util.List;
import java.util.Objects;

public record WeeklyReportData(
        String timezone,
        List<WeeklyReportItem> weeks
) {
    public WeeklyReportData {
        Objects.requireNonNull(timezone);
        weeks = List.copyOf(Objects.requireNonNull(weeks));
    }
}
