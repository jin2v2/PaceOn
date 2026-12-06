package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.MissingSequenceRange;
import com.isixs.paceon.api.running.dto.RunTransferStatus;
import com.isixs.paceon.api.running.dto.RunTransferStatusData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunChunkSequenceRange;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class RunTransferStatusService {

    private final RunSessionRepository runSessionRepository;
    private final RunChunkRepository runChunkRepository;

    public RunTransferStatusService(
            RunSessionRepository runSessionRepository,
            RunChunkRepository runChunkRepository
    ) {
        this.runSessionRepository = runSessionRepository;
        this.runChunkRepository = runChunkRepository;
    }

    @Transactional(readOnly = true)
    public RunTransferStatusData get(Integer userId, UUID runId) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(runId);

        RunSession runSession = runSessionRepository
                .findByRunUuidAndUserId(runId, userId)
                .orElseThrow(RunApiException::runNotFound);
        return getForSession(runSession);
    }

    public RunTransferStatusData getForSession(RunSession runSession) {
        Objects.requireNonNull(runSession);
        Long runSessionId = Objects.requireNonNull(
                runSession.getId(),
                "영속화된 러닝 세션에 ID가 없습니다."
        );
        UUID runId = Objects.requireNonNull(
                runSession.getRunUuid(),
                "영속화된 러닝 세션에 run UUID가 없습니다."
        );

        List<SequenceRange> receivedRanges = loadReceivedRanges(runSessionId);
        return buildStatus(runSession, runId, receivedRanges);
    }

    public RunTransferStatusData getForDeclaredStream(RunSession runSession) {
        Objects.requireNonNull(runSession);
        Long runSessionId = Objects.requireNonNull(
                runSession.getId(),
                "영속화된 러닝 세션에 ID가 없습니다."
        );
        UUID runId = Objects.requireNonNull(
                runSession.getRunUuid(),
                "영속화된 러닝 세션에 run UUID가 없습니다."
        );
        List<SequenceRange> receivedRanges = loadReceivedRanges(runSessionId);
        validateWithinDeclaredRange(runSession, receivedRanges);
        return buildStatus(runSession, runId, receivedRanges);
    }

    private RunTransferStatusData buildStatus(
            RunSession runSession,
            UUID runId,
            List<SequenceRange> receivedRanges
    ) {
        int receivedUniqueSampleCount = countUnique(receivedRanges);
        boolean streamEndReceived = runSession.getStreamEndReceivedAt() != null;

        if (!streamEndReceived) {
            return new RunTransferStatusData(
                    runId,
                    false,
                    null,
                    null,
                    receivedUniqueSampleCount,
                    currentMissingRanges(receivedRanges),
                    RunTransferStatus.RECEIVING
            );
        }

        Integer expectedSampleCount = runSession.getExpectedSampleCount();
        Long lastSequence = runSession.getLastSequence();
        if (expectedSampleCount == null || lastSequence == null) {
            throw RunApiException.transferStateInconsistent();
        }
        List<MissingSequenceRange> missingRanges = expectedMissingRanges(
                expectedSampleCount,
                lastSequence,
                receivedRanges
        );
        RunTransferStatus status = missingRanges.isEmpty()
                ? RunTransferStatus.COMPLETE
                : RunTransferStatus.WAITING_FOR_SAMPLES;

        return new RunTransferStatusData(
                runId,
                true,
                expectedSampleCount,
                lastSequence,
                receivedUniqueSampleCount,
                missingRanges,
                status
        );
    }

    private List<SequenceRange> loadReceivedRanges(Long runSessionId) {
        return mergeOrderedRanges(runChunkRepository.findSequenceRanges(runSessionId));
    }

    private void validateWithinDeclaredRange(
            RunSession runSession,
            List<SequenceRange> receivedRanges
    ) {
        Integer expectedSampleCount = runSession.getExpectedSampleCount();
        Long lastSequence = runSession.getLastSequence();
        if (expectedSampleCount == null || expectedSampleCount < 1 || lastSequence == null) {
            throw RunApiException.transferStateInconsistent();
        }

        long firstSequence;
        try {
            firstSequence = Math.addExact(
                    Math.subtractExact(lastSequence, expectedSampleCount.longValue()),
                    1L
            );
        } catch (ArithmeticException exception) {
            throw RunApiException.transferStateInconsistent();
        }
        if (firstSequence < 0) {
            throw RunApiException.transferStateInconsistent();
        }
        if (!receivedRanges.isEmpty()
                && (receivedRanges.get(0).from() < firstSequence
                || receivedRanges.get(receivedRanges.size() - 1).to() > lastSequence)) {
            throw RunApiException.invalidBatch("종료 선언의 샘플 순번 범위를 벗어난 배치가 존재합니다.");
        }
    }

    private List<SequenceRange> mergeOrderedRanges(List<RunChunkSequenceRange> storedRanges) {
        List<SequenceRange> ordered = storedRanges.stream()
                .map(this::toSequenceRange)
                .toList();

        if (ordered.isEmpty()) {
            return List.of();
        }

        List<SequenceRange> merged = new ArrayList<>();
        long currentFrom = ordered.get(0).from();
        long currentTo = ordered.get(0).to();

        for (int index = 1; index < ordered.size(); index++) {
            SequenceRange next = ordered.get(index);
            boolean touches = currentTo == Long.MAX_VALUE || next.from() <= currentTo + 1;
            if (touches) {
                currentTo = Math.max(currentTo, next.to());
                continue;
            }

            merged.add(new SequenceRange(currentFrom, currentTo));
            currentFrom = next.from();
            currentTo = next.to();
        }
        merged.add(new SequenceRange(currentFrom, currentTo));
        return List.copyOf(merged);
    }

    private SequenceRange toSequenceRange(RunChunkSequenceRange storedRange) {
        Long from = storedRange.getSeqFrom();
        Long to = storedRange.getSeqTo();
        if (from == null || to == null) {
            throw RunApiException.transferStateInconsistent();
        }
        return new SequenceRange(from, to);
    }

    private int countUnique(List<SequenceRange> ranges) {
        long total = 0;
        try {
            for (SequenceRange range : ranges) {
                long size = Math.addExact(Math.subtractExact(range.to(), range.from()), 1);
                total = Math.addExact(total, size);
            }
            return Math.toIntExact(total);
        } catch (ArithmeticException exception) {
            throw RunApiException.transferStateInconsistent();
        }
    }

    private List<MissingSequenceRange> currentMissingRanges(List<SequenceRange> ranges) {
        if (ranges.isEmpty()) {
            return List.of();
        }

        // 종료 전에는 전체 스트림의 시작 순번을 알 수 없으므로,
        // 현재 관측된 최소~최대 순번 사이의 공백만 누락으로 판단한다.
        return missingRanges(
                ranges.get(0).from(),
                ranges.get(ranges.size() - 1).to(),
                ranges
        );
    }

    private List<MissingSequenceRange> expectedMissingRanges(
            int expectedSampleCount,
            long lastSequence,
            List<SequenceRange> receivedRanges
    ) {
        if (expectedSampleCount < 0 || lastSequence < 0) {
            throw RunApiException.transferStateInconsistent();
        }
        if (expectedSampleCount == 0) {
            return List.of();
        }

        long firstSequence;
        try {
            firstSequence = Math.addExact(
                    Math.subtractExact(lastSequence, expectedSampleCount),
                    1
            );
        } catch (ArithmeticException exception) {
            throw RunApiException.transferStateInconsistent();
        }
        if (firstSequence < 0) {
            throw RunApiException.transferStateInconsistent();
        }

        return missingRanges(firstSequence, lastSequence, receivedRanges);
    }

    private List<MissingSequenceRange> missingRanges(
            long expectedFrom,
            long expectedTo,
            List<SequenceRange> receivedRanges
    ) {
        List<MissingSequenceRange> missing = new ArrayList<>();
        long cursor = expectedFrom;

        for (SequenceRange received : receivedRanges) {
            if (received.to() < expectedFrom) {
                continue;
            }
            if (received.from() > expectedTo) {
                break;
            }

            long clippedFrom = Math.max(received.from(), expectedFrom);
            long clippedTo = Math.min(received.to(), expectedTo);
            if (clippedFrom > cursor) {
                missing.add(new MissingSequenceRange(cursor, clippedFrom - 1));
            }
            if (clippedTo >= expectedTo) {
                return List.copyOf(missing);
            }
            cursor = Math.max(cursor, clippedTo + 1);
        }

        if (cursor <= expectedTo) {
            missing.add(new MissingSequenceRange(cursor, expectedTo));
        }
        return List.copyOf(missing);
    }

    private record SequenceRange(long from, long to) {
        private SequenceRange {
            if (from < 0 || to < from) {
                throw RunApiException.transferStateInconsistent();
            }
        }
    }
}
