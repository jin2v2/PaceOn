package com.isixs.paceon.worker.running;

/** Python running-model stays separate. Transport/context contract is pending. */
public interface RunningModelClient {
    RunAnalysis analyze(CommittedRunInput input);
}
