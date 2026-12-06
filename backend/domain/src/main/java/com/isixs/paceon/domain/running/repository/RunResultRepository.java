package com.isixs.paceon.domain.running.repository;

import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.type.RunStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface RunResultRepository extends JpaRepository<RunResult, Long> {

    @Query("""
            SELECT new com.isixs.paceon.domain.running.repository.BadgeRunFact(
                session.id,
                result.distanceM,
                session.runType,
                session.prescriptionId,
                session.startedAt,
                session.endedAt
            )
            FROM RunResult result
            JOIN RunSession session ON session.id = result.runSessionId
            WHERE session.userId = :userId
              AND session.status = :status
            ORDER BY session.endedAt, session.id
            """)
    List<BadgeRunFact> findBadgeRunFacts(
            @Param("userId") Integer userId,
            @Param("status") RunStatus status
    );

    @Query("""
            SELECT new com.isixs.paceon.domain.running.repository.WeeklyRunFact(
                session.endedAt,
                result.distanceM,
                result.durationS,
                result.averagePaceSecondsPerKm
            )
            FROM RunResult result
            JOIN RunSession session ON session.id = result.runSessionId
            WHERE session.userId = :userId
              AND session.status = :status
              AND session.endedAt >= :fromInclusive
              AND session.endedAt < :toExclusive
            ORDER BY session.endedAt, session.id
            """)
    List<WeeklyRunFact> findWeeklyRunFacts(
            @Param("userId") Integer userId,
            @Param("status") RunStatus status,
            @Param("fromInclusive") Instant fromInclusive,
            @Param("toExclusive") Instant toExclusive
    );
}
