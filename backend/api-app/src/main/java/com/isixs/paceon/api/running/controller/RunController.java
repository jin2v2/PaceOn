package com.isixs.paceon.api.running.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.running.dto.RunBatchReceipt;
import com.isixs.paceon.api.running.dto.RunBatchReceiptResponseEnvelope;
import com.isixs.paceon.api.running.dto.RunCreateRequest;
import com.isixs.paceon.api.running.dto.RunCreateResponse;
import com.isixs.paceon.api.running.dto.RunCreateResponseEnvelope;
import com.isixs.paceon.api.running.dto.RunPhoneEventsData;
import com.isixs.paceon.api.running.dto.RunPhoneEventsRequest;
import com.isixs.paceon.api.running.dto.RunPhoneEventsResponseEnvelope;
import com.isixs.paceon.api.running.dto.RunRpeData;
import com.isixs.paceon.api.running.dto.RunRpeRequest;
import com.isixs.paceon.api.running.dto.RunRpeResponseEnvelope;
import com.isixs.paceon.api.running.dto.RunStreamEndRequest;
import com.isixs.paceon.api.running.dto.RunStreamEndResponseEnvelope;
import com.isixs.paceon.api.running.dto.RunStreamEndResult;
import com.isixs.paceon.api.running.dto.RunTransferStatusData;
import com.isixs.paceon.api.running.dto.RunTransferStatusResponseEnvelope;
import com.isixs.paceon.api.running.service.RunBatchService;
import com.isixs.paceon.api.running.service.RunPhoneEventService;
import com.isixs.paceon.api.running.service.RunRpeService;
import com.isixs.paceon.api.running.service.RunService;
import com.isixs.paceon.api.running.service.RunStreamEndService;
import com.isixs.paceon.api.running.service.RunTransferStatusService;
import com.isixs.paceon.domain.running.entity.RunSession;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/runs")
public class RunController {

    private final RunService runService;
    private final RunBatchService runBatchService;
    private final RunTransferStatusService runTransferStatusService;
    private final RunPhoneEventService runPhoneEventService;
    private final RunRpeService runRpeService;
    private final RunStreamEndService runStreamEndService;
    private final CurrentUserProvider currentUserProvider;

    public RunController(
            RunService runService,
            RunBatchService runBatchService,
            RunTransferStatusService runTransferStatusService,
            RunPhoneEventService runPhoneEventService,
            RunRpeService runRpeService,
            RunStreamEndService runStreamEndService,
            CurrentUserProvider currentUserProvider
    ) {
        this.runService = runService;
        this.runBatchService = runBatchService;
        this.runTransferStatusService = runTransferStatusService;
        this.runPhoneEventService = runPhoneEventService;
        this.runRpeService = runRpeService;
        this.runStreamEndService = runStreamEndService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping
    public ResponseEntity<RunCreateResponseEnvelope> create(
            @Valid @RequestBody RunCreateRequest request
    ) {
        Integer userId = currentUserProvider.currentUserId();

        RunSession runSession = runService.create(userId, request);
        RunCreateResponse response = RunCreateResponse.from(runSession);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(new RunCreateResponseEnvelope(response));
    }

    @PutMapping("/{run_id}/batches/{batch_id}")
    public ResponseEntity<RunBatchReceiptResponseEnvelope> storeBatch(
            @PathVariable("run_id") UUID runId,
            @PathVariable("batch_id") UUID batchId,
            @RequestBody byte[] rawBody
    ) {
        Integer userId = currentUserProvider.currentUserId();
        RunBatchReceipt receipt = runBatchService.store(userId, runId, batchId, rawBody);
        HttpStatus status = receipt.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;

        return ResponseEntity
                .status(status)
                .body(new RunBatchReceiptResponseEnvelope(receipt));
    }

    @GetMapping("/{run_id}/transfer-status")
    public ResponseEntity<RunTransferStatusResponseEnvelope> getTransferStatus(
            @PathVariable("run_id") UUID runId
    ) {
        Integer userId = currentUserProvider.currentUserId();
        RunTransferStatusData status = runTransferStatusService.get(userId, runId);

        return ResponseEntity.ok(new RunTransferStatusResponseEnvelope(status));
    }

    @PostMapping("/{run_id}/events")
    public ResponseEntity<RunPhoneEventsResponseEnvelope> storePhoneEvents(
            @PathVariable("run_id") UUID runId,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody RunPhoneEventsRequest request
    ) {
        Integer userId = currentUserProvider.currentUserId();
        RunPhoneEventsData result = runPhoneEventService.store(
                userId,
                runId,
                idempotencyKey,
                request
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(new RunPhoneEventsResponseEnvelope(result));
    }

    @PutMapping("/{run_id}/rpe")
    public ResponseEntity<RunRpeResponseEnvelope> storeRpe(
            @PathVariable("run_id") UUID runId,
            @Valid @RequestBody RunRpeRequest request
    ) {
        Integer userId = currentUserProvider.currentUserId();
        RunRpeData result = runRpeService.store(userId, runId, request.rpeCr10());

        return ResponseEntity
                .status(HttpStatus.ACCEPTED)
                .body(new RunRpeResponseEnvelope(result));
    }

    @PutMapping("/{run_id}/stream-end")
    public ResponseEntity<RunStreamEndResponseEnvelope> endStream(
            @PathVariable("run_id") UUID runId,
            @Valid @RequestBody RunStreamEndRequest request
    ) {
        Integer userId = currentUserProvider.currentUserId();
        RunStreamEndResult result = runStreamEndService.end(userId, runId, request);
        HttpStatus status = result.repeatedDeclaration()
                ? HttpStatus.OK
                : HttpStatus.ACCEPTED;

        return ResponseEntity
                .status(status)
                .body(new RunStreamEndResponseEnvelope(result.data()));
    }
}
