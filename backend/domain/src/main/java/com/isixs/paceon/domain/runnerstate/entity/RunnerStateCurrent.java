package com.isixs.paceon.domain.runnerstate.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Entity
@Table(name = "runner_state_current")
public class RunnerStateCurrent {

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private Integer userId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "state_json", nullable = false)
    private Map<String, Object> stateJson;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RunnerStateCurrent() {
    }

    public Integer getUserId() {
        return userId;
    }

    public Map<String, Object> getStateJson() {
        if (stateJson == null) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(stateJson));
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
