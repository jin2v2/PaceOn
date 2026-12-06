package com.isixs.paceon.api.report.service;

import com.isixs.paceon.api.report.dto.ReportStatus;
import com.isixs.paceon.api.report.dto.RunListData;
import com.isixs.paceon.api.report.dto.RunListItem;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.repository.RunListRow;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
public class RunListService {

    public static final int MAX_SIZE = 50;

    private static final Logger log = LoggerFactory.getLogger(RunListService.class);
    private static final Set<RunStatus> LISTED_STATUSES = Set.of(
            RunStatus.ENDED,
            RunStatus.PROCESSING,
            RunStatus.COMPLETED,
            RunStatus.FAILED
    );

    private final RunSessionRepository runSessionRepository;
    private final RunListCursorCodec cursorCodec;

    public RunListService(
            RunSessionRepository runSessionRepository,
            RunListCursorCodec cursorCodec
    ) {
        this.runSessionRepository = runSessionRepository;
        this.cursorCodec = cursorCodec;
    }

    @Transactional(readOnly = true)
    public RunListData list(Integer userId, String encodedCursor, int size, RunType runType) {
        Objects.requireNonNull(userId);
        validateSize(size);

        RunListCursor cursor = decodeCursor(encodedCursor);
        PageRequest page = PageRequest.of(0, size + 1);
        List<RunListRow> rows = cursor == null
                ? runSessionRepository.findRunListRows(
                        userId,
                        LISTED_STATUSES,
                        runType,
                        page
                )
                : runSessionRepository.findRunListRowsBefore(
                        userId,
                        LISTED_STATUSES,
                        runType,
                        cursor.startedAt(),
                        cursor.runSessionId(),
                        page
                );

        boolean hasNext = rows.size() > size;
        List<RunListRow> visibleRows = hasNext ? rows.subList(0, size) : rows;
        List<RunListItem> items = visibleRows.stream()
                .map(this::toItem)
                .toList();
        String nextCursor = hasNext
                ? encodeCursor(visibleRows.get(visibleRows.size() - 1))
                : null;

        return new RunListData(items, nextCursor);
    }

    private RunListItem toItem(RunListRow row) {
        ReportStatus status = ReportStatusResolver.resolve(row.runStatus(), row.hasResult());
        if (row.runStatus() == RunStatus.COMPLETED && !row.hasResult()) {
            log.warn(
                    "Completed run has no result in list; returning PROCESSING. run_session_id={}, run_id={}",
                    row.runSessionId(),
                    row.runId()
            );
        }
        return RunListItem.from(row, status);
    }

    private String encodeCursor(RunListRow row) {
        return cursorCodec.encode(new RunListCursor(row.startedAt(), row.runSessionId()));
    }

    private RunListCursor decodeCursor(String encodedCursor) {
        if (encodedCursor == null) {
            return null;
        }
        try {
            return cursorCodec.decode(encodedCursor);
        } catch (IllegalArgumentException exception) {
            throw RunApiException.invalidRequest("cursor 값을 확인해 주세요.");
        }
    }

    private void validateSize(int size) {
        if (size < 1 || size > MAX_SIZE) {
            throw RunApiException.invalidRequest("size는 1 이상 50 이하여야 합니다.");
        }
    }
}
