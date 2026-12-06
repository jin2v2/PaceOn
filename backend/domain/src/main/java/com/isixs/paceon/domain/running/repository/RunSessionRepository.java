package com.isixs.paceon.domain.running.repository;

import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface RunSessionRepository extends JpaRepository<RunSession, Long> {

    boolean existsByRunUuid(UUID runUuid);

    Optional<RunSession> findByRunUuid(UUID runUuid);

    boolean existsByPrescriptionId(Long prescriptionId);

    Optional<RunSession> findByRunUuidAndUserId(UUID runUuid, Integer userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT session
            FROM RunSession session
            WHERE session.runUuid = :runUuid
              AND session.userId = :userId
            """)
    Optional<RunSession> findOwnedByRunUuidForUpdate(
            @Param("runUuid") UUID runUuid,
            @Param("userId") Integer userId
    );

    boolean existsByUserIdAndRunTypeAndStatus(
            Integer userId,
            RunType runType,
            RunStatus status
    );

    @Query("""
            SELECT new com.isixs.paceon.domain.running.repository.TestRunAttemptRow(
                session.id,
                session.runUuid,
                session.runType,
                session.status,
                session.createdAt,
                session.endedAt,
                result.runSessionId
            )
            FROM RunSession session
            LEFT JOIN RunResult result ON result.runSessionId = session.id
            WHERE session.userId = :userId
              AND session.runType IN :runTypes
            ORDER BY session.createdAt DESC, session.id DESC
            """)
    List<TestRunAttemptRow> findTestRunAttempts(
            @Param("userId") Integer userId,
            @Param("runTypes") Set<RunType> runTypes
    );

    @Query("""
            SELECT new com.isixs.paceon.domain.running.repository.RunListRow(
                session.id,
                session.runUuid,
                session.runType,
                session.status,
                session.startedAt,
                session.endedAt,
                session.createdAt,
                result.runSessionId,
                result.distanceM,
                result.durationS,
                result.averagePaceSecondsPerKm,
                result.averageHeartRateBpm
            )
            FROM RunSession session
            LEFT JOIN RunResult result ON result.runSessionId = session.id
            WHERE session.userId = :userId
              AND session.status IN :statuses
              AND session.startedAt IS NOT NULL
              AND (:runType IS NULL OR session.runType = :runType)
            ORDER BY session.startedAt DESC, session.id DESC
            """)
    List<RunListRow> findRunListRows(
            @Param("userId") Integer userId,
            @Param("statuses") Set<RunStatus> statuses,
            @Param("runType") RunType runType,
            Pageable pageable
    );

    @Query("""
            SELECT new com.isixs.paceon.domain.running.repository.RunListRow(
                session.id,
                session.runUuid,
                session.runType,
                session.status,
                session.startedAt,
                session.endedAt,
                session.createdAt,
                result.runSessionId,
                result.distanceM,
                result.durationS,
                result.averagePaceSecondsPerKm,
                result.averageHeartRateBpm
            )
            FROM RunSession session
            LEFT JOIN RunResult result ON result.runSessionId = session.id
            WHERE session.userId = :userId
              AND session.status IN :statuses
              AND session.startedAt IS NOT NULL
              AND (:runType IS NULL OR session.runType = :runType)
              AND (
                    session.startedAt < :cursorStartedAt
                    OR (
                        session.startedAt = :cursorStartedAt
                        AND session.id < :cursorRunSessionId
                    )
              )
            ORDER BY session.startedAt DESC, session.id DESC
            """)
    List<RunListRow> findRunListRowsBefore(
            @Param("userId") Integer userId,
            @Param("statuses") Set<RunStatus> statuses,
            @Param("runType") RunType runType,
            @Param("cursorStartedAt") Instant cursorStartedAt,
            @Param("cursorRunSessionId") Long cursorRunSessionId,
            Pageable pageable
    );

    @Query("""
            SELECT session
            FROM RunSession session
            WHERE session.status = :status
              AND session.endedAt BETWEEN :endedAfter AND :endedBefore
              AND session.lastSequence IS NOT NULL
              AND session.expectedSampleCount IS NOT NULL
              AND session.id > :idAfter
            ORDER BY session.id ASC
            """)
    List<RunSession> findRecoverableEndedSessions(
            @Param("status") RunStatus status,
            @Param("endedAfter") Instant endedAfter,
            @Param("endedBefore") Instant endedBefore,
            @Param("idAfter") Long idAfter,
            Pageable pageable
    );
}
