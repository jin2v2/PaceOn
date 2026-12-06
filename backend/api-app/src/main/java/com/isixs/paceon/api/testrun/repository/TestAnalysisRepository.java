package com.isixs.paceon.api.testrun.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.testrun.type.TestInitializationStatus;
import com.isixs.paceon.api.testrun.type.TestStepStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TestAnalysisRepository {

    private static final Logger log = LoggerFactory.getLogger(TestAnalysisRepository.class);
    private static final Map<RunType, String> INITIAL_TEST_KEYS = Map.of(
            RunType.TEST_EASY20, "r1",
            RunType.TEST_6MIN, "r2",
            RunType.TEST_12MIN, "r3"
    );

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public TestAnalysisRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    public Optional<TestAnalysisSnapshot> findByUserId(Integer userId) {
        Objects.requireNonNull(userId);
        Optional<RawRow> row = jdbcClient.sql("""
                        SELECT test_status::text AS test_status,
                               analysis_status,
                               input_fingerprint,
                               checked_at
                        FROM paceon_worker.test_analysis
                        WHERE user_id = :userId
                        """)
                .param("userId", userId)
                .query((resultSet, rowNumber) -> new RawRow(
                        resultSet.getString("test_status"),
                        resultSet.getString("analysis_status"),
                        resultSet.getString("input_fingerprint"),
                        resultSet.getObject("checked_at", OffsetDateTime.class).toInstant()
                ))
                .optional();

        return row.flatMap(value -> parse(
                value.testStatusJson(),
                value.analysisStatus(),
                value.inputFingerprint(),
                value.checkedAt(),
                userId
        ));
    }

    Optional<TestAnalysisSnapshot> parse(
            String testStatusJson,
            String analysisStatus,
            String inputFingerprint,
            Instant checkedAt,
            Integer userId
    ) {
        try {
            JsonNode status = objectMapper.readTree(testStatusJson);
            TestInitializationStatus initialization = TestInitializationStatus.valueOf(
                    requiredText(status, "initialization_status")
            );
            JsonNode testNodes = requiredObject(status, "tests");
            Map<RunType, TestAnalysisSnapshot.AnalyzedTestStep> tests = new EnumMap<>(RunType.class);
            for (Map.Entry<RunType, String> entry : INITIAL_TEST_KEYS.entrySet()) {
                JsonNode test = requiredObject(testNodes, entry.getValue());
                TestStepStatus stepStatus = TestStepStatus.valueOf(requiredText(test, "status"));
                UUID runId = optionalUuid(test.get("run_id"));
                tests.put(entry.getKey(), new TestAnalysisSnapshot.AnalyzedTestStep(stepStatus, runId));
            }

            Map<UUID, String> invalidReasons = invalidReasons(status.get("invalid_test_reasons"));
            LocalDate retestDueAt = optionalDate(status.get("retest_due_at"));
            return Optional.of(new TestAnalysisSnapshot(
                    initialization,
                    tests,
                    invalidReasons,
                    retestDueAt,
                    analysisStatus,
                    inputFingerprint,
                    checkedAt
            ));
        } catch (JsonProcessingException | IllegalArgumentException | NullPointerException exception) {
            log.warn("Invalid test analysis projection; treating user as not ready. user_id={}", userId, exception);
            return Optional.empty();
        }
    }

    private JsonNode requiredObject(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || !value.isObject()) {
            throw new IllegalArgumentException("Missing object field: " + field);
        }
        return value;
    }

    private String requiredText(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || !value.isTextual() || value.textValue().isBlank()) {
            throw new IllegalArgumentException("Missing text field: " + field);
        }
        return value.textValue();
    }

    private UUID optionalUuid(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("run_id must be a UUID string or null");
        }
        return UUID.fromString(value.textValue());
    }

    private LocalDate optionalDate(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("retest_due_at must be a date string or null");
        }
        return LocalDate.parse(value.textValue());
    }

    private Map<UUID, String> invalidReasons(JsonNode value) {
        if (value == null || value.isNull()) {
            return Map.of();
        }
        if (!value.isObject()) {
            throw new IllegalArgumentException("invalid_test_reasons must be an object");
        }
        Map<UUID, String> reasons = new LinkedHashMap<>();
        value.fields().forEachRemaining(entry -> {
            if (!entry.getValue().isTextual() || entry.getValue().textValue().isBlank()) {
                throw new IllegalArgumentException("Invalid test reason for run_id=" + entry.getKey());
            }
            reasons.put(UUID.fromString(entry.getKey()), entry.getValue().textValue());
        });
        return reasons;
    }

    private record RawRow(
            String testStatusJson,
            String analysisStatus,
            String inputFingerprint,
            Instant checkedAt
    ) {
    }
}
