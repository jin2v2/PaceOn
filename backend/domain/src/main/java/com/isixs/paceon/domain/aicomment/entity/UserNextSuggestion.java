package com.isixs.paceon.domain.aicomment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

/**
 * 사용자당 하나인 다음 세션 제안.
 *
 * <p>러닝이 끝날 때 만들어 두고, 다음 러닝을 시작할 때 읽기만 한다. 그래야 시작 화면에
 * LLM 지연이 실리지 않는다. 새 러닝이 끝나면 덮어쓴다.
 *
 * <p>존과 시간은 룰이 정하고 문장만 LLM 이 쓴다. 둘을 같은 행에 두어 값과 문장이 어긋나지
 * 않게 한다.
 */
@Entity
@Table(name = "user_next_suggestions")
public class UserNextSuggestion {

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private Integer userId;

    @Column(name = "zone_label", nullable = false, length = 20)
    private String zoneLabel;

    @Column(name = "minutes", nullable = false)
    private Integer minutes;

    /** 근거절. 룰이 이유를 주지 않은 날에는 없다. */
    @Column(name = "reason", length = 200)
    private String reason;

    @Column(name = "action", nullable = false, length = 300)
    private String action;

    @Column(name = "source_run_session_id")
    private Long sourceRunSessionId;

    @Column(name = "model", length = 100)
    private String model;

    @Column(name = "prompt_version", length = 50)
    private String promptVersion;

    /** 신선도 판단에 쓴다. 오래된 제안은 읽는 쪽에서 기본값으로 대체한다. */
    @Column(name = "generated_at", nullable = false)
    private Instant generatedAt;

    protected UserNextSuggestion() {
    }

    private UserNextSuggestion(Integer userId) {
        this.userId = Objects.requireNonNull(userId);
    }

    public static UserNextSuggestion of(Integer userId) {
        return new UserNextSuggestion(userId);
    }

    public void update(
            String zoneLabel,
            Integer minutes,
            String reason,
            String action,
            Long sourceRunSessionId,
            String model,
            String promptVersion,
            Instant generatedAt
    ) {
        this.zoneLabel = Objects.requireNonNull(zoneLabel);
        this.minutes = Objects.requireNonNull(minutes);
        this.reason = reason;
        this.action = Objects.requireNonNull(action);
        this.sourceRunSessionId = sourceRunSessionId;
        this.model = model;
        this.promptVersion = promptVersion;
        this.generatedAt = Objects.requireNonNull(generatedAt);
    }

    public Integer getUserId() {
        return userId;
    }

    public String getZoneLabel() {
        return zoneLabel;
    }

    public Integer getMinutes() {
        return minutes;
    }

    public String getReason() {
        return reason;
    }

    public String getAction() {
        return action;
    }

    public Long getSourceRunSessionId() {
        return sourceRunSessionId;
    }

    public Instant getGeneratedAt() {
        return generatedAt;
    }
}
