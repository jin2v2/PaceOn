package com.isixs.paceon.domain.aicomment.repository;

import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * AI 코멘트 입력 조립에만 쓰는 조회 전용 리포지토리.
 *
 * <p>기존 리포지토리를 건드리지 않으려고 따로 뒀다. 쓰기 메서드를 추가하지 않는다.
 */
public interface AiCommentRunFactRepository extends Repository<RunResult, Long> {

    /**
     * "평소" 기준선이 될 최근 러닝들. 테스트 러닝과 오늘 러닝은 제외한다.
     *
     * <p>최대 노력 테스트가 섞이면 중앙값이 망가진다.
     */
    @Query("""
            SELECT new com.isixs.paceon.domain.aicomment.repository.RecentRunFact(
                result.distanceM,
                result.averagePaceSecondsPerKm,
                result.averageHeartRateBpm,
                session.endedAt
            )
            FROM RunResult result
            JOIN RunSession session ON session.id = result.runSessionId
            WHERE session.userId = :userId
              AND session.status = :status
              AND session.runType = :runType
              AND session.id <> :excludeSessionId
            ORDER BY session.endedAt DESC, session.id DESC
            """)
    List<RecentRunFact> findRecentFacts(
            @Param("userId") Integer userId,
            @Param("status") RunStatus status,
            @Param("runType") RunType runType,
            @Param("excludeSessionId") Long excludeSessionId,
            Pageable pageable
    );

    /** 완료한 러닝의 누적 건수. 테스트 러닝도 센다. */
    @Query("""
            SELECT count(result)
            FROM RunResult result
            JOIN RunSession session ON session.id = result.runSessionId
            WHERE session.userId = :userId
              AND session.status = :status
            """)
    long countCompleted(
            @Param("userId") Integer userId,
            @Param("status") RunStatus status
    );

    /** 직전 완료 러닝의 종료 시각. 간격(며칠 만인지) 계산에 쓴다. */
    @Query("""
            SELECT max(session.endedAt)
            FROM RunResult result
            JOIN RunSession session ON session.id = result.runSessionId
            WHERE session.userId = :userId
              AND session.status = :status
              AND session.id <> :excludeSessionId
              AND session.endedAt < :before
            """)
    Optional<Instant> findPreviousEndedAt(
            @Param("userId") Integer userId,
            @Param("status") RunStatus status,
            @Param("excludeSessionId") Long excludeSessionId,
            @Param("before") Instant before
    );
}
