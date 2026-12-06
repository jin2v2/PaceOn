package com.isixs.paceon.api.running.repository;

import com.isixs.paceon.domain.running.repository.RunResultReader;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcRunResultReader implements RunResultReader {

    private final JdbcClient jdbcClient;

    public JdbcRunResultReader(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public boolean existsByRunSessionId(Long runSessionId) {
        return jdbcClient.sql("select count(*) from run_results where run_session_id = :runSessionId")
                .param("runSessionId", runSessionId)
                .query(Long.class)
                .single() > 0;
    }
}
