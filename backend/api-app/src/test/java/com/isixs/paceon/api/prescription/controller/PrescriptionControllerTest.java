package com.isixs.paceon.api.prescription.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.prescription.dto.PrescriptionData;
import com.isixs.paceon.api.prescription.dto.PrescriptionSegmentData;
import com.isixs.paceon.api.prescription.exception.PrescriptionApiException;
import com.isixs.paceon.api.prescription.exception.PrescriptionExceptionHandler;
import com.isixs.paceon.api.prescription.service.PrescriptionCreationService;
import com.isixs.paceon.api.prescription.service.PrescriptionQueryService;
import com.isixs.paceon.domain.prescription.type.SegmentType;
import com.isixs.paceon.domain.prescription.type.Zone;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class PrescriptionControllerTest {

    @Mock PrescriptionCreationService service;
    @Mock PrescriptionQueryService queryService;
    @Mock CurrentUserProvider currentUser;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new PrescriptionController(service, queryService, currentUser))
                .setControllerAdvice(new PrescriptionExceptionHandler())
                .build();
        lenient().when(currentUser.currentUserId()).thenReturn(42);
    }

    @Test
    void createsPrescriptionWithIdempotencyKey() throws Exception {
        when(service.create(any(), any(), any())).thenReturn(response());

        mvc.perform(post("/api/prescriptions")
                        .header("Idempotency-Key", "prescription-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requested_zone":"Z2","available_min":40}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.prescription_id").value(501))
                .andExpect(jsonPath("$.data.requested_zone").value("Z2"))
                .andExpect(jsonPath("$.data.segments[0].segment_type").value("JOG"))
                .andExpect(jsonPath("$.data.model_context").doesNotExist());

        verify(service).create(42, "prescription-001", new com.isixs.paceon.api.prescription.dto.PrescriptionCreateRequest(
                Zone.Z2,
                40
        ));
    }

    @Test
    void rejectsOutOfRangeAvailableMinutes() throws Exception {
        mvc.perform(post("/api/prescriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requested_zone":"Z2","available_min":241}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.error.details.availableMin").exists());

        verifyNoInteractions(service);
    }

    @Test
    void mapsPrescriptionBusinessError() throws Exception {
        when(service.create(any(), any(), any()))
                .thenThrow(PrescriptionApiException.runnerStateNotReady());

        mvc.perform(post("/api/prescriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requested_zone":"Z2","available_min":40}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("RUNNER_STATE_NOT_READY"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty());
    }

    @Test
    void getsOwnedPrescriptionWithoutInternalModelContext() throws Exception {
        when(queryService.get(42, 501L)).thenReturn(response());

        mvc.perform(get("/api/prescriptions/501"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.prescription_id").value(501))
                .andExpect(jsonPath("$.data.requested_zone").value("Z2"))
                .andExpect(jsonPath("$.data.segments[0].segment_no").value(0))
                .andExpect(jsonPath("$.data.segments[0].segment_type").value("JOG"))
                .andExpect(jsonPath("$.data.model_context").doesNotExist());

        verify(queryService).get(42, 501L);
    }

    @Test
    void mapsMissingOrForeignPrescriptionToNotFound() throws Exception {
        when(queryService.get(42, 999L))
                .thenThrow(PrescriptionApiException.prescriptionNotFound());

        mvc.perform(get("/api/prescriptions/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("PRESCRIPTION_NOT_FOUND"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty());
    }

    @Test
    void rejectsNonNumericPrescriptionId() throws Exception {
        mvc.perform(get("/api/prescriptions/not-a-number"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(queryService);
    }

    private PrescriptionData response() {
        return new PrescriptionData(
                501L,
                Zone.Z2,
                Zone.Z2,
                40,
                6_200,
                false,
                List.of(),
                List.of(new PrescriptionSegmentData(0, SegmentType.JOG, 2_400, 387, (short) 145)),
                Instant.parse("2026-09-22T00:00:00Z")
        );
    }
}
