package com.isixs.paceon.domain.running.repository;

import com.isixs.paceon.domain.running.entity.RunChunk;
import com.isixs.paceon.domain.running.entity.RunChunkId;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RunChunkRepository extends JpaRepository<RunChunk, RunChunkId> {

    @Modifying
    @Query(value = """
            INSERT INTO run_chunks (
                run_session_id,
                batch_id,
                seq_from,
                seq_to,
                body,
                body_hash,
                received_at
            ) VALUES (
                :runSessionId,
                :batchId,
                :seqFrom,
                :seqTo,
                :body,
                :bodyHash,
                :receivedAt
            )
            ON CONFLICT (run_session_id, batch_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("runSessionId") Long runSessionId,
            @Param("batchId") UUID batchId,
            @Param("seqFrom") Long seqFrom,
            @Param("seqTo") Long seqTo,
            @Param("body") byte[] body,
            @Param("bodyHash") String bodyHash,
            @Param("receivedAt") Instant receivedAt
    );

    Optional<RunChunk> findByRunSessionIdAndBatchId(Long runSessionId, UUID batchId);

    @Query("""
            SELECT
                chunk.seqFrom AS seqFrom,
                chunk.seqTo AS seqTo
            FROM RunChunk chunk
            WHERE chunk.runSessionId = :runSessionId
            ORDER BY chunk.seqFrom, chunk.seqTo
            """)
    List<RunChunkSequenceRange> findSequenceRanges(
            @Param("runSessionId") Long runSessionId
    );

    @Query("""
            SELECT chunk
            FROM RunChunk chunk
            WHERE chunk.runSessionId = :runSessionId
              AND chunk.seqFrom <= :seqTo
              AND chunk.seqTo >= :seqFrom
            """)
    List<RunChunk> findOverlapping(
            @Param("runSessionId") Long runSessionId,
            @Param("seqFrom") Long seqFrom,
            @Param("seqTo") Long seqTo
    );

    @Query("""
            SELECT
                chunk.runSessionId AS runSessionId,
                chunk.batchId AS batchId
            FROM RunChunk chunk
            WHERE chunk.relayedAt IS NULL
              AND chunk.receivedAt <= :receivedBefore
            ORDER BY chunk.receivedAt, chunk.runSessionId, chunk.batchId
            """)
    List<RunChunkRelayCandidate> findPendingRelayCandidates(
            @Param("receivedBefore") Instant receivedBefore,
            Pageable pageable
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE RunChunk chunk
            SET chunk.relayedAt = :relayedAt
            WHERE chunk.runSessionId = :runSessionId
              AND chunk.batchId = :batchId
              AND chunk.relayedAt IS NULL
            """)
    int markRelayedIfPending(
            @Param("runSessionId") Long runSessionId,
            @Param("batchId") UUID batchId,
            @Param("relayedAt") Instant relayedAt
    );
}
