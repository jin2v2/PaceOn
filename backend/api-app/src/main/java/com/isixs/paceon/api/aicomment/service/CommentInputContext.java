package com.isixs.paceon.api.aicomment.service;

import com.isixs.paceon.domain.aicomment.repository.RecentRunFact;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 입력 조립에 필요한 재료를 모두 모은 것.
 *
 * <p>DB 조회는 {@link CommentInputLoader} 가 하고, 변환은 {@link CommentInputBuilder} 가 한다.
 * 둘을 나눠야 변환을 DB 없이 테스트할 수 있다.
 *
 * @param reportJson        {@code run_results.report_json}
 * @param stateJson         {@code runner_state_current.state_json}
 * @param recentRuns        평소 비교 모수. 테스트 러닝과 오늘 러닝은 이미 빠져 있다
 * @param runCount          완료한 러닝 누적 건수
 * @param daysSinceLastRun  직전 러닝과의 간격. 첫 러닝이면 null
 * @param runDate           러닝 날짜 (사용자 시간대 기준)
 * @param testRun           테스트 러닝 여부
 */
public record CommentInputContext(
        Map<String, Object> reportJson,
        Map<String, Object> stateJson,
        List<RecentRunFact> recentRuns,
        long runCount,
        Integer daysSinceLastRun,
        LocalDate runDate,
        boolean testRun
) {
}
