package com.isixs.paceon.api.running.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.running.dto.RunBatchReceipt;
import com.isixs.paceon.api.running.dto.RunCreateRequest;
import com.isixs.paceon.api.running.dto.MissingSequenceRange;
import com.isixs.paceon.api.running.dto.RunPhoneEventsData;
import com.isixs.paceon.api.running.dto.RunPhoneEventsRequest;
import com.isixs.paceon.api.running.dto.RunRpeData;
import com.isixs.paceon.api.running.dto.RunStreamEndData;
import com.isixs.paceon.api.running.dto.RunStreamEndRequest;
import com.isixs.paceon.api.running.dto.RunStreamEndResult;
import com.isixs.paceon.api.running.dto.RunTransferStatus;
import com.isixs.paceon.api.running.dto.RunTransferStatusData;
import com.isixs.paceon.api.running.exception.RunExceptionHandler;
import com.isixs.paceon.api.running.service.RunBatchService;
import com.isixs.paceon.api.running.service.RunPhoneEventService;
import com.isixs.paceon.api.running.service.RunRpeService;
import com.isixs.paceon.api.running.service.RunService;
import com.isixs.paceon.api.running.service.RunStreamEndService;
import com.isixs.paceon.api.running.service.RunTransferStatusService;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class RunControllerTest {

    @Mock
    private RunService runService;

    @Mock
    private RunBatchService runBatchService;

    @Mock
    private RunTransferStatusService runTransferStatusService;

    @Mock
    private RunPhoneEventService runPhoneEventService;

    @Mock
    private RunRpeService runRpeService;

    @Mock
    private RunStreamEndService runStreamEndService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        CurrentUserProvider currentUserProvider = () -> 1;
        RunController controller = new RunController(
                runService,
                runBatchService,
                runTransferStatusService,
                runPhoneEventService,
                runRpeService,
                runStreamEndService,
                currentUserProvider
        );

        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new RunExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void createsRunSession() throws Exception {
        UUID runId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-09-16T01:00:00Z");
        RunSession runSession = RunSession.create(
                1,
                null,
                runId,
                RunType.TEST_EASY20,
                createdAt
        );

        given(runService.create(eq(1), anyRequest(runId))).willReturn(runSession);

        mockMvc.perform(post("/api/runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "run_id": "%s",
                                  "run_type": "TEST_EASY20",
                                  "prescription_id": null
                                }
                                """.formatted(runId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.run_id").value(runId.toString()))
                .andExpect(jsonPath("$.data.run_type").value("TEST_EASY20"))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.created_at").value("2026-09-16T01:00:00Z"));
    }

    @Test
    void returnsRequestTraceIdOnError() throws Exception {
        UUID runId = UUID.randomUUID();
        MDC.put("traceId", "trace-123");
        given(runService.create(eq(1), anyRequest(runId)))
                .willThrow(com.isixs.paceon.api.running.exception.RunApiException.duplicateRunId());

        mockMvc.perform(post("/api/runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "run_id": "%s",
                                  "run_type": "TEST_EASY20",
                                  "prescription_id": null
                                }
                                """.formatted(runId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("RUN_ID_DUPLICATE"))
                .andExpect(jsonPath("$.trace_id").value("trace-123"));
    }

    @Test
    void storesNewRunBatch() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        RunBatchReceipt receipt = new RunBatchReceipt(
                runId,
                batchId,
                10,
                10,
                1,
                true,
                false
        );
        given(runBatchService.store(eq(1), eq(runId), eq(batchId), any(byte[].class)))
                .willReturn(receipt);

        mockMvc.perform(put("/api/runs/{run_id}/batches/{batch_id}", runId, batchId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBatchBody(runId, batchId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.clientRunId").value(runId.toString()))
                .andExpect(jsonPath("$.data.batchId").value(batchId.toString()))
                .andExpect(jsonPath("$.data.sequenceStart").value(10))
                .andExpect(jsonPath("$.data.sequenceEnd").value(10))
                .andExpect(jsonPath("$.data.sampleCount").value(1))
                .andExpect(jsonPath("$.data.durablyStored").value(true))
                .andExpect(jsonPath("$.data.duplicate").value(false));
    }

    @Test
    void returnsOkForDuplicateRunBatch() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        RunBatchReceipt receipt = new RunBatchReceipt(
                runId,
                batchId,
                10,
                10,
                1,
                true,
                true
        );
        given(runBatchService.store(eq(1), eq(runId), eq(batchId), any(byte[].class)))
                .willReturn(receipt);

        mockMvc.perform(put("/api/runs/{run_id}/batches/{batch_id}", runId, batchId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBatchBody(runId, batchId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.duplicate").value(true));
    }

    @Test
    void returnsRunTransferStatus() throws Exception {
        UUID runId = UUID.randomUUID();
        RunTransferStatusData transferStatus = new RunTransferStatusData(
                runId,
                true,
                1211,
                1211L,
                1210,
                List.of(new MissingSequenceRange(800, 800)),
                RunTransferStatus.WAITING_FOR_SAMPLES
        );
        given(runTransferStatusService.get(1, runId)).willReturn(transferStatus);

        mockMvc.perform(get("/api/runs/{run_id}/transfer-status", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run_id").value(runId.toString()))
                .andExpect(jsonPath("$.data.stream_end_received").value(true))
                .andExpect(jsonPath("$.data.expected_sample_count").value(1211))
                .andExpect(jsonPath("$.data.last_sequence").value(1211))
                .andExpect(jsonPath("$.data.received_unique_sample_count").value(1210))
                .andExpect(jsonPath("$.data.missing_ranges[0].from").value(800))
                .andExpect(jsonPath("$.data.missing_ranges[0].to").value(800))
                .andExpect(jsonPath("$.data.transfer_status").value("WAITING_FOR_SAMPLES"));
    }

    @Test
    void storesPhoneEvents() throws Exception {
        UUID runId = UUID.randomUUID();
        given(runPhoneEventService.store(
                eq(1),
                eq(runId),
                eq("event-request-1"),
                any(RunPhoneEventsRequest.class)
        )).willReturn(new RunPhoneEventsData(runId, 2));

        mockMvc.perform(post("/api/runs/{run_id}/events", runId)
                        .header("Idempotency-Key", "event-request-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "events": [
                                    {
                                      "occurred_at_ms": 1789441800000,
                                      "event_type": "SEGMENT_START",
                                      "segment_no": 0
                                    },
                                    {
                                      "occurred_at_ms": 1789441830000,
                                      "event_type": "APP_BACKGROUND",
                                      "segment_no": null
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.run_id").value(runId.toString()))
                .andExpect(jsonPath("$.data.accepted_count").value(2));
    }

    @Test
    void rejectsEmptyPhoneEvents() throws Exception {
        UUID runId = UUID.randomUUID();

        mockMvc.perform(post("/api/runs/{run_id}/events", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "events": []
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    void storesRpe() throws Exception {
        UUID runId = UUID.randomUUID();
        given(runRpeService.store(1, runId, (short) 6))
                .willReturn(new RunRpeData(runId, (short) 6, true));

        mockMvc.perform(put("/api/runs/{run_id}/rpe", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "rpe_cr10": 6
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.run_id").value(runId.toString()))
                .andExpect(jsonPath("$.data.rpe_cr10").value(6))
                .andExpect(jsonPath("$.data.reprocessing").value(true));
    }

    @Test
    void rejectsRpeOutsideCr10Range() throws Exception {
        UUID runId = UUID.randomUUID();

        mockMvc.perform(put("/api/runs/{run_id}/rpe", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "rpe_cr10": 11
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    void acceptsRunStreamEnd() throws Exception {
        UUID runId = UUID.randomUUID();
        RunStreamEndData data = new RunStreamEndData(
                runId,
                true,
                3,
                3L,
                2,
                List.of(new MissingSequenceRange(2, 2)),
                RunTransferStatus.WAITING_FOR_SAMPLES,
                false
        );
        given(runStreamEndService.end(
                eq(1),
                eq(runId),
                any(RunStreamEndRequest.class)
        )).willReturn(new RunStreamEndResult(data, false));

        mockMvc.perform(put("/api/runs/{run_id}/stream-end", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "type": "RUN_METRICS_STREAM_ENDED",
                                  "schemaVersion": 2,
                                  "clientRunId": "%s",
                                  "totalSampleCount": 3,
                                  "lastSequence": 3
                                }
                                """.formatted(runId)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.run_id").value(runId.toString()))
                .andExpect(jsonPath("$.data.transfer_status").value("WAITING_FOR_SAMPLES"))
                .andExpect(jsonPath("$.data.processing_started").value(false))
                .andExpect(jsonPath("$.data.missing_ranges[0].from").value(2));
    }

    @Test
    void returnsOkForRepeatedRunStreamEnd() throws Exception {
        UUID runId = UUID.randomUUID();
        RunStreamEndData data = new RunStreamEndData(
                runId,
                true,
                1,
                1L,
                1,
                List.of(),
                RunTransferStatus.COMPLETE,
                true
        );
        given(runStreamEndService.end(
                eq(1),
                eq(runId),
                any(RunStreamEndRequest.class)
        )).willReturn(new RunStreamEndResult(data, true));

        mockMvc.perform(put("/api/runs/{run_id}/stream-end", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "type": "RUN_METRICS_STREAM_ENDED",
                                  "schemaVersion": 2,
                                  "clientRunId": "%s",
                                  "totalSampleCount": 1,
                                  "lastSequence": 1
                                }
                                """.formatted(runId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transfer_status").value("COMPLETE"))
                .andExpect(jsonPath("$.data.processing_started").value(true));
    }

    private RunCreateRequest anyRequest(UUID runId) {
        return org.mockito.ArgumentMatchers.argThat(request ->
                request.runId().equals(runId)
                        && request.runType() == RunType.TEST_EASY20
                        && request.prescriptionId() == null
        );
    }

    private String validBatchBody(UUID runId, UUID batchId) {
        return """
                {
                  "type": "RUN_METRICS_BATCH",
                  "schemaVersion": 2,
                  "batchId": "%s",
                  "clientRunId": "%s",
                  "sequenceStart": 10,
                  "sequenceEnd": 10,
                  "sampleCount": 1,
                  "samples": [
                    {
                      "seq": 10,
                      "capturedAt": "2026-09-16T01:00:00Z",
                      "heartRate": null,
                      "pace": null,
                      "speed": null,
                      "distance": null,
                      "location": null,
                      "state": "ACTIVE"
                    }
                  ]
                }
                """.formatted(batchId, runId);
    }
}
