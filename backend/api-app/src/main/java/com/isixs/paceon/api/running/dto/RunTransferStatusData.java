package com.isixs.paceon.api.running.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.UUID;

public record RunTransferStatusData(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("stream_end_received")
        boolean streamEndReceived,

        @JsonProperty("expected_sample_count")
        Integer expectedSampleCount,

        @JsonProperty("last_sequence")
        Long lastSequence,

        @JsonProperty("received_unique_sample_count")
        int receivedUniqueSampleCount,

        @JsonProperty("missing_ranges")
        List<MissingSequenceRange> missingRanges,

        @JsonProperty("transfer_status")
        RunTransferStatus transferStatus
) {
    public RunTransferStatusData {
        missingRanges = List.copyOf(missingRanges);
    }
}
