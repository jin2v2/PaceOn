package com.isixs.paceon.api.running.repository;

import com.isixs.paceon.domain.running.repository.PrescriptionReader;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class JdbcPrescriptionReader implements PrescriptionReader {

    private final JdbcClient jdbcClient;

    public JdbcPrescriptionReader(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<Integer> findOwnerUserId(Long prescriptionId) {
        return jdbcClient.sql("select user_id from prescriptions where id = :prescriptionId")
                .param("prescriptionId", prescriptionId)
                .query(Integer.class)
                .optional();
    }
}
