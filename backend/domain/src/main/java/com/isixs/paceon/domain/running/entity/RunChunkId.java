package com.isixs.paceon.domain.running.entity;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

public class RunChunkId implements Serializable {

    private Long runSessionId;
    private UUID batchId;

    public RunChunkId() {
    }

    public RunChunkId(Long runSessionId, UUID batchId) {
        this.runSessionId = runSessionId;
        this.batchId = batchId;
    }

    public Long getRunSessionId() {
        return runSessionId;
    }

    public UUID getBatchId() {
        return batchId;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (!(object instanceof RunChunkId that)) {
            return false;
        }
        return Objects.equals(runSessionId, that.runSessionId)
                && Objects.equals(batchId, that.batchId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(runSessionId, batchId);
    }
}
