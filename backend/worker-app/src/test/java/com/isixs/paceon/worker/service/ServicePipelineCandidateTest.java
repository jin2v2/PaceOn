package com.isixs.paceon.worker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ServicePipelineCandidateTest {
    @Test void retryCandidatesUseTheConfiguredDatabaseThreshold() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet rows = mock(ResultSet.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(false);
        var pipeline = new ServicePipeline(() -> connection, null, null);

        Instant before = Instant.now().minusSeconds(31);
        assertThat(pipeline.candidates(20, Duration.ofSeconds(30))).isEmpty();
        Instant after = Instant.now().minusSeconds(29);

        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(query.capture());
        assertThat(query.getValue()).contains("p.last_status IS DISTINCT FROM 'RETRY_ANALYSIS_ERROR'");
        ArgumentCaptor<Timestamp> threshold = ArgumentCaptor.forClass(Timestamp.class);
        verify(statement).setTimestamp(eq(1), threshold.capture());
        assertThat(threshold.getValue().toInstant()).isBetween(before, after);
        verify(statement).setInt(2, 20);
    }

    @Test void negativeRetryBackoffIsRejectedBeforeOpeningTheDatabase() {
        var pipeline = new ServicePipeline(() -> { throw new AssertionError("database must not be opened"); }, null, null);
        assertThatThrownBy(() -> pipeline.candidates(20, Duration.ofMillis(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void aFailedAnalysisCannotReuseAnOtherwiseUnchangedCheckpoint() {
        String fingerprint = "a".repeat(64);

        assertThat(ServicePipeline.canReuseCheckpoint(fingerprint, fingerprint, "READY")).isTrue();
        assertThat(ServicePipeline.canReuseCheckpoint(fingerprint, fingerprint, "RETRY_ANALYSIS_ERROR")).isFalse();
        assertThat(ServicePipeline.canReuseCheckpoint(fingerprint, "b".repeat(64), "READY")).isFalse();
    }
}
