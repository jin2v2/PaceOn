package com.isixs.paceon.api.aicomment.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AI 코멘트 정책값.
 *
 * <p>환경변수를 직접 참조한다. {@code application.yml} 을 건드리지 않으려는 의도이며,
 * 기본값만으로도 동작한다.
 */
@Component
public class AiCommentProperties {

    private final int recentSampleSize;
    private final int minSamplesForCompare;
    private final int minRunsForTrend;
    private final int fallbackMinutes;
    private final int suggestionMaxAgeDays;

    public AiCommentProperties(
            @Value("${AI_COMMENT_RECENT_SAMPLE_SIZE:5}") int recentSampleSize,
            @Value("${AI_COMMENT_MIN_SAMPLES_FOR_COMPARE:3}") int minSamplesForCompare,
            @Value("${AI_COMMENT_MIN_RUNS_FOR_TREND:3}") int minRunsForTrend,
            @Value("${AI_COMMENT_FALLBACK_MINUTES:30}") int fallbackMinutes,
            @Value("${AI_COMMENT_SUGGESTION_MAX_AGE_DAYS:7}") int suggestionMaxAgeDays
    ) {
        this.recentSampleSize = recentSampleSize;
        this.minSamplesForCompare = minSamplesForCompare;
        this.minRunsForTrend = minRunsForTrend;
        this.fallbackMinutes = fallbackMinutes;
        this.suggestionMaxAgeDays = suggestionMaxAgeDays;
    }

    /** "평소" 기준선을 만들 최근 러닝 수. */
    public int recentSampleSize() {
        return recentSampleSize;
    }

    /** 이 건수 미만이면 평소 비교 블록을 넣지 않는다. */
    public int minSamplesForCompare() {
        return minSamplesForCompare;
    }

    /** 누적 러닝이 이 건수 미만이면 추세 블록을 넣지 않는다. */
    public int minRunsForTrend() {
        return minRunsForTrend;
    }

    /**
     * 시간을 계산할 수 없을 때 쓸 값(분).
     *
     * <p>평범한 날의 시간은 편한 거리와 존 페이스로 계산한다(§8-1). 러너 상태에 그 값이
     * 아직 없는 초기에만 이 값을 쓴다.
     */
    public int fallbackMinutes() {
        return fallbackMinutes;
    }

    /**
     * 제안을 며칠까지 유효하게 볼지.
     *
     * <p>제안은 러닝이 끝날 때 만들고 다음 러닝을 시작할 때 읽는다. 그 사이가 길어지면
     * "지난번에 ~했으니" 가 어색해지고 러너 상태도 달라진다.
     */
    public int suggestionMaxAgeDays() {
        return suggestionMaxAgeDays;
    }
}
