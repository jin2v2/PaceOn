package com.isixs.paceon.api.prescription.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Repository
public class PrescriptionContextRegistrar {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public PrescriptionContextRegistrar(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    public void register(
            Integer userId,
            Long prescriptionId,
            Instant createdAt,
            JsonNode modelContext
    ) {
        String json;
        try {
            json = objectMapper.writeValueAsString(modelContext);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("model_context cannot be serialized", exception);
        }

        jdbcClient.sql("""
                        SELECT paceon_worker.register_prescription_context(
                            :userId,
                            :prescriptionId,
                            :createdAt,
                            CAST(:modelContext AS jsonb)
                        )
                        """)
                .param("userId", userId)
                .param("prescriptionId", prescriptionId)
                .param(
                        "createdAt",
                        OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE
                )
                .param("modelContext", json)
                .query((resultSet, rowNumber) -> resultSet.getObject(1))
                .single();
    }
}
