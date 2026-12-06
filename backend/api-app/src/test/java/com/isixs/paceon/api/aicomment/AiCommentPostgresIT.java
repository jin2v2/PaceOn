package com.isixs.paceon.api.aicomment;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.api.aicomment.client.GmsClient;
import com.isixs.paceon.api.aicomment.dto.NextSuggestionData;
import com.isixs.paceon.api.aicomment.dto.RunCommentData;
import com.isixs.paceon.api.aicomment.service.AiCommentReadService;
import com.isixs.paceon.api.aicomment.service.AiCommentService;
import com.isixs.paceon.api.aicomment.service.CommentInputBuilder;
import com.isixs.paceon.api.aicomment.service.CommentInputLoader;
import com.isixs.paceon.domain.aicomment.type.AiCommentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static com.isixs.paceon.api.aicomment.AiCommentFixtures.MAPPER;
import static com.isixs.paceon.api.aicomment.AiCommentFixtures.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 진짜 PostgreSQL 에 대고 도는 통합 테스트.
 *
 * <p>다른 테스트는 전부 H2 다. H2 의 PostgreSQL 호환 모드는 {@code jsonb} 를 흉내 낼 뿐이라
 * 통과해도 운영에서 다를 수 있다. {@code report_json} / {@code state_json} 을 읽어
 * {@code comment_json} 을 쓰는 이 기능은 그 위험이 가장 큰 자리다.
 *
 * <p>스키마를 Flyway {@code V2__ai_comment_schema.sql} 로 만들고 {@code ddl-auto=none} 으로 띄운다.
 * 엔티티가 그 파일과 어긋나면 여기서 터진다. H2 쪽은 엔티티에서 테이블을 만들어 내므로
 * 어긋나도 모른다.
 *
 * <p>환경변수가 있을 때만 돈다. worker 의 {@code ServicePipelinePostgresTest} 와 같은 방식이라
 * CI 와 다른 사람의 로컬 실행에는 영향이 없다.
 *
 * <pre>
 * docker run -d --name paceon-ai-test -p 55432:5432 -e POSTGRES_DB=paceon_ai_test
 *     -e POSTGRES_USER=paceon -e POSTGRES_PASSWORD=paceon postgres:16-alpine
 *
 * # 주변 테이블. worker 의 합성 스키마를 빌려 쓴다.
 * psql ... -f backend/worker-app/src/test/resources/service/service-schema.sql
 *
 * # 그 파일이 api-app 엔티티보다 오래돼서 run_sessions 에 두 칸이 없다.
 * ALTER TABLE run_sessions ADD COLUMN IF NOT EXISTS created_at timestamptz,
 *                          ADD COLUMN IF NOT EXISTS raw_uri text;
 *
 * # 이 기능의 테이블. 검증 대상이다.
 * psql ... -f backend/api-app/src/main/resources/db/migration/public/V2__ai_comment_schema.sql
 *
 * PACEON_AI_COMMENT_TEST_JDBC_URL=jdbc:postgresql://127.0.0.1:55432/paceon_ai_test
 * PACEON_AI_COMMENT_TEST_DB_USER=paceon PACEON_AI_COMMENT_TEST_DB_PASSWORD=paceon
 *   ./gradlew :api-app:test --tests '*AiCommentPostgresIT*'
 * </pre>
 */
@SpringBootTest(properties = "paceon.auth.google.client-id=test-client")
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "PACEON_AI_COMMENT_TEST_JDBC_URL", matches = "jdbc:postgresql://.+")
class AiCommentPostgresIT {

    private static final String SCENARIO = "01-as-planned";
    private static final long SESSION_ID = 1L;
    private static final int USER_ID = 9001;

    /** 픽스처의 {@code run_count} 12 와 {@code days_since_last_run} 3 을 그대로 만든다. */
    private static final int PAST_RUNS = 11;
    private static final int DAYS_SINCE_LAST_RUN = 3;

    /** 검증을 통과하는 응답. 01-as-planned 의 제안은 편함 / 20분이다. */
    private static final String RESPONSE = """
            {
              "headline": "계획대로 잘 달렸어요",
              "sections": {
                "today": "오늘은 계획대로 마쳤어요.",
                "character": "후반이 조금 더 빨랐어요.",
                "vs_usual": "평소보다 빠르게 달렸어요.",
                "trend": "이번 주 첫 러닝이에요."
              },
              "suggestion_action": "오늘은 편한 강도로 20분 뛰어볼까요?"
            }
            """;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("PACEON_AI_COMMENT_TEST_JDBC_URL"));
        registry.add("spring.datasource.username", () -> System.getenv("PACEON_AI_COMMENT_TEST_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("PACEON_AI_COMMENT_TEST_DB_PASSWORD"));
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        // 스키마는 SQL 파일이 만든다. 엔티티가 거기에 맞는지 보는 게 이 테스트의 목적이다.
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("GMS_API_KEY", () -> "test-key");
    }

    @MockitoBean
    GmsClient gmsClient;

    @Autowired JdbcTemplate jdbc;
    @Autowired AiCommentService aiCommentService;
    @Autowired AiCommentReadService readService;
    @Autowired CommentInputLoader inputLoader;
    @Autowired CommentInputBuilder inputBuilder;

    private UUID runUuid;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM user_next_suggestions");
        jdbc.update("DELETE FROM run_report_comments");
        jdbc.update("DELETE FROM run_results");
        jdbc.update("DELETE FROM run_sessions");
        jdbc.update("DELETE FROM runner_state_current");
        jdbc.update("DELETE FROM users");

        JsonNode fx = fixture(SCENARIO);
        JsonNode session = fx.get("run_session");
        runUuid = UUID.fromString(session.get("run_uuid").asText());
        Instant startedAt = Instant.parse(session.get("started_at").asText());

        jdbc.update("""
                INSERT INTO users(id, profile_completed, consent_granted, is_active, created_at)
                VALUES (?, true, true, true, now())
                """, USER_ID);
        jdbc.update("""
                INSERT INTO runner_state_current(user_id, state_json, updated_at)
                VALUES (?, ?::jsonb, now())
                """, USER_ID, fx.get("runner_state").get("state_json").toString());

        insertToday(fx.get("run_result"), startedAt, Instant.parse(session.get("ended_at").asText()));

        // "평소" 기준선 5건. 가장 최근이 3일 전이어야 days_since_last_run 이 픽스처와 같아진다.
        JsonNode recent = fx.get("recent_runs");
        for (int i = 0; i < recent.size(); i++) {
            insertPastRun(SESSION_ID + 1 + i, recent.get(i),
                    startedAt.minus(Duration.ofDays(DAYS_SINCE_LAST_RUN + i)));
        }
        // 나머지는 누적 건수(run_count)만 채운다. 기준선 5건보다 확실히 오래됐다.
        for (int i = recent.size(); i < PAST_RUNS; i++) {
            insertPastRun(SESSION_ID + 1 + i, recent.get(0), startedAt.minus(Duration.ofDays(30L + i)));
        }
    }

    /**
     * 진짜 {@code jsonb} 에서 읽어도 참조 구현과 같은 입력이 나오는지 본다.
     *
     * <p>이 테스트가 이 파일의 핵심이다. 9개 시나리오 대조는 H2 에서 이미 하고 있고,
     * 여기서는 {@code jsonb} 왕복이 그 결과를 바꾸지 않는다는 것만 확인하면 된다.
     */
    @Test
    void buildsTheSameInputFromRealPostgresAsTheReferenceImplementation() throws Exception {
        Map<String, Object> input = inputLoader.load(SESSION_ID).map(inputBuilder::build).orElseThrow();

        JsonNode produced = MAPPER.readTree(MAPPER.writeValueAsString(input));
        assertThat(produced).isEqualTo(fixture(SCENARIO).get("expected"));
    }

    @Test
    void storesTheCommentAndTheSuggestionAsJsonb() {
        given(gmsClient.complete(any(), any())).willReturn(RESPONSE);

        aiCommentService.handle(SESSION_ID);

        assertThat(queryString("SELECT status FROM run_report_comments WHERE run_session_id = " + SESSION_ID))
                .isEqualTo("READY");

        // jsonb 연산자로 꺼내 본다. 문자열 컬럼처럼 저장됐다면 이 조회가 실패한다.
        assertThat(queryString("SELECT comment_json ->> 'headline' FROM run_report_comments"
                + " WHERE run_session_id = " + SESSION_ID))
                .isEqualTo("계획대로 잘 달렸어요");
        assertThat(queryString("SELECT comment_json -> 'sections' ->> 'today' FROM run_report_comments"
                + " WHERE run_session_id = " + SESSION_ID))
                .isEqualTo("오늘은 계획대로 마쳤어요.");

        assertThat(jdbc.queryForObject(
                "SELECT minutes FROM user_next_suggestions WHERE user_id = ?", Integer.class, USER_ID))
                .isEqualTo(20);
    }

    @Test
    void readsBackThroughTheQueryServices() {
        given(gmsClient.complete(any(), any())).willReturn(RESPONSE);
        aiCommentService.handle(SESSION_ID);

        RunCommentData comment = readService.comment(USER_ID, runUuid);
        assertThat(comment.commentStatus()).isEqualTo(AiCommentStatus.READY);
        assertThat(comment.commentJson()).containsKey("sections");
        assertThat(comment.commentJson().get("headline")).isEqualTo("계획대로 잘 달렸어요");

        NextSuggestionData suggestion = readService.nextSuggestion(USER_ID);
        assertThat(suggestion.nextSuggestion()).isNotNull();
        assertThat(suggestion.nextSuggestion().zoneLabel()).isEqualTo("편함");
        assertThat(suggestion.nextSuggestion().action()).isEqualTo("오늘은 편한 강도로 20분 뛰어볼까요?");
    }

    @Test
    void doesNotCallTheModelTwiceForTheSameReport() {
        given(gmsClient.complete(any(), any())).willReturn(RESPONSE);

        aiCommentService.handle(SESSION_ID);
        aiCommentService.handle(SESSION_ID);

        verify(gmsClient, times(1)).complete(any(), any());
    }

    @Test
    void remakesTheCommentAfterTheReportIsReprocessed() {
        given(gmsClient.complete(any(), any())).willReturn(RESPONSE);
        aiCommentService.handle(SESSION_ID);

        jdbc.update("UPDATE run_results SET processed_at = processed_at + interval '10 minutes'"
                + " WHERE run_session_id = ?", SESSION_ID);
        aiCommentService.handle(SESSION_ID);

        verify(gmsClient, times(2)).complete(any(), any());
    }

    // ---------------------------------------------------------------- 보조

    private String queryString(String sql) {
        return jdbc.queryForObject(sql, String.class);
    }

    private void insertToday(JsonNode result, Instant startedAt, Instant endedAt) {
        insertSession(SESSION_ID, runUuid, startedAt, endedAt);
        jdbc.update("""
                INSERT INTO run_results(run_session_id, distance_m, elapsed_s, duration_s,
                                        avg_pace_sec_per_km, avg_hr_bpm, report_json, processed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                """,
                SESSION_ID,
                result.get("distance_m").asDouble(),
                result.get("elapsed_s").asInt(),
                result.get("duration_s").asInt(),
                result.get("avg_pace_sec_per_km").asInt(),
                (short) result.get("avg_hr_bpm").asInt(),
                result.get("report_json").toString(),
                Timestamp.from(endedAt));
    }

    private void insertPastRun(long sessionId, JsonNode fact, Instant endedAt) {
        insertSession(sessionId, UUID.randomUUID(), endedAt.minusSeconds(1_800), endedAt);
        jdbc.update("""
                INSERT INTO run_results(run_session_id, distance_m, elapsed_s, duration_s,
                                        avg_pace_sec_per_km, avg_hr_bpm, report_json, processed_at)
                VALUES (?, ?, 1800, 1800, ?, ?, '{}'::jsonb, ?)
                """,
                sessionId,
                fact.get("distance_m").asDouble(),
                fact.get("avg_pace_sec_per_km").asInt(),
                (short) fact.get("avg_hr_bpm").asInt(),
                Timestamp.from(endedAt));
    }

    private void insertSession(long sessionId, UUID uuid, Instant startedAt, Instant endedAt) {
        jdbc.update("""
                INSERT INTO run_sessions(id, run_uuid, user_id, run_type, status, started_at, ended_at)
                VALUES (?, ?, ?, 'DAILY', 'COMPLETED', ?, ?)
                """, sessionId, uuid, USER_ID, Timestamp.from(startedAt), Timestamp.from(endedAt));
    }
}
