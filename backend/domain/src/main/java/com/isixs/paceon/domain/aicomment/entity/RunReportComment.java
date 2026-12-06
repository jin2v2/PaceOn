package com.isixs.paceon.domain.aicomment.entity;

import com.isixs.paceon.domain.aicomment.type.AiCommentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * 러닝 하나의 AI 해설.
 *
 * <p>{@code run_results.report_json} 과 따로 둔다. 리포트는 로그에서 다시 계산할 수 있는
 * 결정적 산출물이고 재처리 때 덮어써지므로, 비결정적인 LLM 출력을 섞으면 문장이 유실된다.
 */
@Entity
@Table(name = "run_report_comments")
public class RunReportComment {

    @Id
    @Column(name = "run_session_id", nullable = false, updatable = false)
    private Long runSessionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AiCommentStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "comment_json")
    private Map<String, Object> commentJson;

    /**
     * 어느 리포트를 근거로 만들었는지.
     *
     * <p>리포트가 재처리되면 {@code run_results.processed_at} 이 바뀐다. 그 값과 다르면
     * 코멘트를 다시 만든다. 리포트에 revision 컬럼이 없어 이 값을 대신 쓴다.
     */
    @Column(name = "source_processed_at", nullable = false)
    private Instant sourceProcessedAt;

    @Column(name = "model", length = 100)
    private String model;

    @Column(name = "prompt_version", length = 50)
    private String promptVersion;

    /** 무한 재시도를 막는다. 일시적 오류로 영구 실패하는 것도 함께 막는다. */
    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RunReportComment() {
    }

    private RunReportComment(Long runSessionId, Instant sourceProcessedAt, Instant now) {
        this.runSessionId = Objects.requireNonNull(runSessionId);
        this.sourceProcessedAt = Objects.requireNonNull(sourceProcessedAt);
        this.status = AiCommentStatus.PENDING;
        this.attemptCount = 0;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static RunReportComment pending(Long runSessionId, Instant sourceProcessedAt, Instant now) {
        return new RunReportComment(runSessionId, sourceProcessedAt, now);
    }

    /** 새 리포트를 근거로 다시 만든다. 이전 시도 횟수는 리셋한다. */
    public void restart(Instant sourceProcessedAt, Instant now) {
        this.sourceProcessedAt = Objects.requireNonNull(sourceProcessedAt);
        this.status = AiCommentStatus.PENDING;
        this.commentJson = null;
        this.failureReason = null;
        this.attemptCount = 0;
        this.updatedAt = now;
    }

    public void markReady(Map<String, Object> commentJson, String model, String promptVersion, Instant now) {
        this.status = AiCommentStatus.READY;
        this.commentJson = Map.copyOf(Objects.requireNonNull(commentJson));
        this.model = model;
        this.promptVersion = promptVersion;
        this.failureReason = null;
        this.attemptCount = this.attemptCount + 1;
        this.updatedAt = now;
    }

    public void markFailed(String failureReason, String model, String promptVersion, Instant now) {
        this.status = AiCommentStatus.FAILED;
        this.commentJson = null;
        this.model = model;
        this.promptVersion = promptVersion;
        this.failureReason = abbreviate(failureReason);
        this.attemptCount = this.attemptCount + 1;
        this.updatedAt = now;
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= 500 ? text : text.substring(0, 500);
    }

    public Long getRunSessionId() {
        return runSessionId;
    }

    public AiCommentStatus getStatus() {
        return status;
    }

    public Map<String, Object> getCommentJson() {
        return commentJson == null ? null : Map.copyOf(commentJson);
    }

    public Instant getSourceProcessedAt() {
        return sourceProcessedAt;
    }

    public String getModel() {
        return model;
    }

    public String getPromptVersion() {
        return promptVersion;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
