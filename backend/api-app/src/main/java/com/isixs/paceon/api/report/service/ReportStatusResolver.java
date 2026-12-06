package com.isixs.paceon.api.report.service;

import com.isixs.paceon.api.report.dto.ReportStatus;
import com.isixs.paceon.domain.running.type.RunStatus;

import java.util.Objects;

public final class ReportStatusResolver {

    private ReportStatusResolver() {
    }

    public static ReportStatus resolve(RunStatus runStatus, boolean resultExists) {
        Objects.requireNonNull(runStatus);
        return switch (runStatus) {
            case CREATED, RUNNING, PAUSED -> ReportStatus.PENDING;
            case ENDED, PROCESSING -> ReportStatus.PROCESSING;
            case COMPLETED -> resultExists ? ReportStatus.READY : ReportStatus.PROCESSING;
            case FAILED -> ReportStatus.FAILED;
        };
    }
}
