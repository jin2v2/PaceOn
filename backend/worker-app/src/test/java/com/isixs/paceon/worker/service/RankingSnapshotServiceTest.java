package com.isixs.paceon.worker.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class RankingSnapshotServiceTest {

    @Test
    void skipsAggregationAndWritesWhenLatestEligibleRunIsInANewerWeek() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement snapshotQuery = mock(PreparedStatement.class);
        PreparedStatement latestRunQuery = mock(PreparedStatement.class);
        ResultSet snapshot = mock(ResultSet.class);
        ResultSet latestRun = mock(ResultSet.class);
        when(connection.prepareStatement(anyString())).thenReturn(snapshotQuery, latestRunQuery);
        when(snapshotQuery.executeQuery()).thenReturn(snapshot);
        when(snapshot.next()).thenReturn(true);
        when(snapshot.getDate(1)).thenReturn(Date.valueOf("2026-09-14"));
        when(latestRunQuery.executeQuery()).thenReturn(latestRun);
        when(latestRun.next()).thenReturn(true);
        when(latestRun.getTimestamp(1)).thenReturn(Timestamp.from(Instant.parse("2026-09-20T15:00:00Z")));

        assertThat(new RankingSnapshotService().recompute(connection, 7)).isFalse();

        verify(connection, times(2)).prepareStatement(anyString());
        verifyNoMoreInteractions(connection);
        verify(snapshotQuery, never()).executeUpdate();
        verify(latestRunQuery, never()).executeUpdate();
    }

    @Test
    void calculatesWeekStartAtSeoulMondayBoundary() {
        assertThat(RankingSnapshotService.weekStartFor(
                Instant.parse("2026-09-20T14:59:59Z")))
                .hasToString("2026-09-14");
        assertThat(RankingSnapshotService.weekStartFor(
                Instant.parse("2026-09-20T15:00:00Z")))
                .hasToString("2026-09-21");
    }

    @Test
    void roundsTheWeeklyDecimalSumToWholeMetersUsingHalfUp() {
        assertThat(RankingSnapshotService.roundedWholeMeters(new BigDecimal("3000.4")))
                .isEqualTo(3000L);
        assertThat(RankingSnapshotService.roundedWholeMeters(new BigDecimal("3000.5")))
                .isEqualTo(3001L);
    }
}
