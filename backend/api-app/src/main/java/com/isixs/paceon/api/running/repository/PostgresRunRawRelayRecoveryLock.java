package com.isixs.paceon.api.running.repository;

import com.isixs.paceon.api.running.service.RunRawRelayRecoveryLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

@Component
@ConditionalOnProperty(
        name = "paceon.running.raw-relay.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class PostgresRunRawRelayRecoveryLock implements RunRawRelayRecoveryLock {

    private static final Logger log = LoggerFactory.getLogger(PostgresRunRawRelayRecoveryLock.class);
    private static final long LOCK_KEY = 7_251_273_128L;

    private final JdbcTemplate jdbcTemplate;

    public PostgresRunRawRelayRecoveryLock(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public boolean executeWithLock(Runnable action) {
        Boolean executed = jdbcTemplate.execute((ConnectionCallback<Boolean>) connection -> {
            if (!queryBoolean(connection.prepareStatement("select pg_try_advisory_lock(?)"))) {
                return false;
            }
            try {
                action.run();
                return true;
            } finally {
                if (!queryBoolean(connection.prepareStatement("select pg_advisory_unlock(?)"))) {
                    log.warn("run.raw relay recovery advisory lock was not held during unlock");
                }
            }
        });
        return Boolean.TRUE.equals(executed);
    }

    private boolean queryBoolean(PreparedStatement statement) throws SQLException {
        try (statement) {
            statement.setLong(1, LOCK_KEY);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }
}
