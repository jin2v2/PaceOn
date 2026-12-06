package com.isixs.paceon.worker.results;

import java.io.IOException;

/** Service DB adapter must atomically check ownership, input/context/state versions,
 * upsert results/state, and write report-ready outbox BEFORE returning PERSISTED.
 * STAGED is local durable acceptance only; it must never publish run.report.ready. */
public interface AnalysisResultSink {
    enum Outcome { STAGED, PERSISTED }
    Outcome accept(AnalysisCompletedEvent event) throws IOException;
}
