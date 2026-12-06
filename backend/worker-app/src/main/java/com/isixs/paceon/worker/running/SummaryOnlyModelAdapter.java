package com.isixs.paceon.worker.running;

import java.util.List;

public final class SummaryOnlyModelAdapter implements RunningModelClient {
    @Override
    public RunAnalysis analyze(CommittedRunInput input) {
        // Neither average HR nor cumulative distance can reconstruct real samples.
        return new RunAnalysis(RunAnalysis.Status.INPUT_UNSUPPORTED, List.of(
                "heart_rate_timeseries_not_collected", "distance_timeseries_not_available",
                "model_context_and_transport_not_bound"));
    }
}
