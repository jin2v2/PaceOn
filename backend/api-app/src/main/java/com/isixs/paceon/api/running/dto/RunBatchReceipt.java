package com.isixs.paceon.api.running.dto;

import java.util.UUID;

public record RunBatchReceipt(
        UUID clientRunId,
        UUID batchId,
        long sequenceStart,
        long sequenceEnd,
        int sampleCount,
        boolean durablyStored,
        boolean duplicate
) {
}
