package com.isixs.paceon.worker.running;

import com.fasterxml.jackson.databind.JsonNode;

/** App-summary v2 original upload, not sensor time-series input. */
public record CommittedRunInput(RunInputReference reference, JsonNode payload, String payloadSha256,
                                String payloadJson) {
    public CommittedRunInput(RunInputReference reference, JsonNode payload, String payloadSha256) {
        this(reference, payload, payloadSha256, null);
    }
}
