package com.isixs.paceon.worker.running;

import java.util.List;

public record RunAnalysis(Status status, List<String> reasons, PreparedModelResult modelResult,
                          SummaryModelResult summaryResult) {
    public enum Status { INPUT_UNSUPPORTED, MODEL_OUTPUT_PREPARED, SUMMARY_ONLY }

    public RunAnalysis(Status status, List<String> reasons) { this(status, reasons, null, null); }
    public RunAnalysis(Status status, List<String> reasons, PreparedModelResult result) {
        this(status, reasons, result, null);
    }

    public RunAnalysis {
        if (status == null || reasons == null
                || (status == Status.INPUT_UNSUPPORTED && (reasons.isEmpty() || modelResult != null || summaryResult != null))
                || (status == Status.MODEL_OUTPUT_PREPARED && (modelResult == null || summaryResult != null))
                || (status == Status.SUMMARY_ONLY && (summaryResult == null || modelResult != null || reasons.isEmpty()))) {
            throw new IllegalArgumentException("Analysis status and result disagree");
        }
        reasons = List.copyOf(reasons);
    }
}
