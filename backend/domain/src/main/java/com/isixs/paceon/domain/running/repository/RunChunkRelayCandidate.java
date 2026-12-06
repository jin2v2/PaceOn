package com.isixs.paceon.domain.running.repository;

import java.util.UUID;

public interface RunChunkRelayCandidate {

    Long getRunSessionId();

    UUID getBatchId();
}
