package com.isixs.paceon.api.running.repository;

import com.isixs.paceon.domain.running.entity.RunChunk;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunChunkRelayCandidate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class RunChunkRelayRepositoryTest {

    @Autowired
    private RunChunkRepository runChunkRepository;

    @Test
    void findsPendingChunkAndMarksItRelayedOnlyOnce() {
        UUID batchId = UUID.randomUUID();
        RunChunk chunk = runChunkRepository.saveAndFlush(RunChunk.create(
                9001L,
                batchId,
                1L,
                1L,
                new byte[]{1, 2, 3},
                "a".repeat(64),
                Instant.parse("2026-09-17T03:00:04Z")
        ));

        List<RunChunkRelayCandidate> pending = runChunkRepository
                .findPendingRelayCandidates(
                        Instant.parse("2026-09-17T03:00:05Z"),
                        PageRequest.of(0, 100)
                );
        int firstUpdate = runChunkRepository.markRelayedIfPending(
                chunk.getRunSessionId(),
                batchId,
                Instant.parse("2026-09-17T03:01:00Z")
        );
        int secondUpdate = runChunkRepository.markRelayedIfPending(
                chunk.getRunSessionId(),
                batchId,
                Instant.parse("2026-09-17T03:02:00Z")
        );

        assertThat(pending).extracting(RunChunkRelayCandidate::getBatchId).containsExactly(batchId);
        assertThat(firstUpdate).isEqualTo(1);
        assertThat(secondUpdate).isZero();
        RunChunk relayed = runChunkRepository
                .findByRunSessionIdAndBatchId(9001L, batchId)
                .orElseThrow();
        assertThat(relayed.getRelayedAt()).isEqualTo(Instant.parse("2026-09-17T03:01:00Z"));
    }
}
