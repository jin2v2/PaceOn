package com.isixs.paceon.api.prescription.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PrescriptionContextRegistrarTest {

    @Test
    void bindsCreatedAtAsTimestampWithTimeZone() throws Exception {
        JdbcClient jdbcClient = mock(JdbcClient.class);
        JdbcClient.StatementSpec statement = mock(JdbcClient.StatementSpec.class);
        @SuppressWarnings("unchecked")
        JdbcClient.MappedQuerySpec<Object> query = mock(JdbcClient.MappedQuerySpec.class);
        when(jdbcClient.sql(anyString())).thenReturn(statement);
        when(statement.param(anyString(), any())).thenReturn(statement);
        when(statement.param(anyString(), any(), eq(Types.TIMESTAMP_WITH_TIMEZONE)))
                .thenReturn(statement);
        when(statement.query(any(RowMapper.class))).thenReturn(query);
        when(query.single()).thenReturn(new Object());

        Instant createdAt = Instant.parse("2026-09-22T02:24:58.123456Z");
        var registrar = new PrescriptionContextRegistrar(jdbcClient, new ObjectMapper());

        registrar.register(
                1,
                10L,
                createdAt,
                new ObjectMapper().readTree("{\"user_id\":1}")
        );

        verify(statement).param(
                "createdAt",
                OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC),
                Types.TIMESTAMP_WITH_TIMEZONE
        );
    }
}
