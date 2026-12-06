package com.isixs.paceon.api.prescription.controller;

import com.isixs.paceon.api.auth.token.JwtTokenProvider;
import com.isixs.paceon.domain.prescription.entity.Prescription;
import com.isixs.paceon.domain.prescription.entity.PrescriptionSegment;
import com.isixs.paceon.domain.prescription.repository.PrescriptionRepository;
import com.isixs.paceon.domain.prescription.repository.PrescriptionSegmentRepository;
import com.isixs.paceon.domain.prescription.type.SegmentType;
import com.isixs.paceon.domain.prescription.type.Zone;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PrescriptionQueryControllerIntegrationTest {

    private static final Instant CREATED_AT = Instant.parse("2026-09-22T00:00:00Z");

    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider tokens;
    @Autowired UserRepository users;
    @Autowired PrescriptionRepository prescriptions;
    @Autowired PrescriptionSegmentRepository segments;

    private User viewer;
    private Prescription owned;
    private Prescription foreign;

    @BeforeEach
    void setUp() {
        viewer = users.saveAndFlush(User.createGoogleUser(UUID.randomUUID().toString(), CREATED_AT));
        User other = users.saveAndFlush(User.createGoogleUser(UUID.randomUUID().toString(), CREATED_AT));
        owned = savePrescription(viewer.getId(), Zone.Z2);
        foreign = savePrescription(other.getId(), Zone.Z3);
    }

    @Test
    void returnsOwnedPrescriptionThroughAuthenticatedEndpoint() throws Exception {
        mvc.perform(get("/api/prescriptions/{id}", owned.getId())
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.prescription_id").value(owned.getId()))
                .andExpect(jsonPath("$.data.requested_zone").value("Z2"))
                .andExpect(jsonPath("$.data.segments.length()").value(2))
                .andExpect(jsonPath("$.data.segments[0].segment_no").value(0))
                .andExpect(jsonPath("$.data.segments[1].segment_no").value(1))
                .andExpect(jsonPath("$.data.model_context").doesNotExist());
    }

    @Test
    void hidesForeignAndMissingPrescriptionsBehindSameNotFoundResponse() throws Exception {
        mvc.perform(get("/api/prescriptions/{id}", foreign.getId())
                        .header("Authorization", bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("PRESCRIPTION_NOT_FOUND"));

        mvc.perform(get("/api/prescriptions/{id}", Long.MAX_VALUE)
                        .header("Authorization", bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("PRESCRIPTION_NOT_FOUND"));
    }

    @Test
    void rejectsInvalidPrescriptionIds() throws Exception {
        mvc.perform(get("/api/prescriptions/0")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));

        mvc.perform(get("/api/prescriptions/not-a-number")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    private Prescription savePrescription(Integer userId, Zone zone) {
        Prescription prescription = prescriptions.saveAndFlush(Prescription.create(
                userId,
                zone,
                zone,
                (short) 40,
                6_200,
                false,
                List.of(),
                null,
                null,
                CREATED_AT
        ));
        segments.saveAllAndFlush(List.of(
                PrescriptionSegment.create(
                        prescription.getId(), (short) 1, SegmentType.JOG, 2_100, 387, (short) 145
                ),
                PrescriptionSegment.create(
                        prescription.getId(), (short) 0, SegmentType.WU, 300, 420, (short) 130
                )
        ));
        return prescription;
    }

    private String bearer() {
        return "Bearer " + tokens.issue(viewer.getId()).value();
    }
}
