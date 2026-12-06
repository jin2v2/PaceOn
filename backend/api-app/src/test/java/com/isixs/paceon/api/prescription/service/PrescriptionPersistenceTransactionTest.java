package com.isixs.paceon.api.prescription.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.isixs.paceon.api.prescription.client.PrescriptionModelPlan;
import com.isixs.paceon.api.prescription.repository.PrescriptionContextRegistrar;
import com.isixs.paceon.domain.prescription.repository.PrescriptionRepository;
import com.isixs.paceon.domain.prescription.repository.PrescriptionSegmentRepository;
import com.isixs.paceon.domain.prescription.type.SegmentType;
import com.isixs.paceon.domain.prescription.type.Zone;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

@SpringBootTest(properties = "paceon.auth.google.client-id=test-client")
@ActiveProfiles("test")
class PrescriptionPersistenceTransactionTest {

    @Autowired PrescriptionPersistenceService persistence;
    @Autowired PrescriptionRepository prescriptions;
    @Autowired PrescriptionSegmentRepository segments;
    @MockBean PrescriptionContextRegistrar contextRegistrar;

    @BeforeEach
    void clear() {
        segments.deleteAll();
        prescriptions.deleteAll();
    }

    @Test
    void contextRegistrationFailureRollsBackPrescriptionAndSegments() {
        doThrow(new IllegalStateException("context registration failed"))
                .when(contextRegistrar).register(any(), any(), any(), any());

        assertThatThrownBy(() -> persistence.save(
                42,
                plan(),
                new PrescriptionRequestHashes(null, null)
        )).isInstanceOf(IllegalStateException.class);

        assertThat(prescriptions.count()).isZero();
        assertThat(segments.count()).isZero();
    }

    private PrescriptionModelPlan plan() {
        ObjectNode context = new ObjectMapper().createObjectNode();
        context.put("user_id", "42");
        context.put("requested_zone", "Z2");
        context.put("zone", "Z2");
        context.put("available_min", 40);
        context.put("total_min", 40.0);
        context.put("dist_km", 6.2);
        context.put("avg_pace_sec_km", 387.0);
        context.put("capped", false);
        context.putArray("flags");
        context.put("confidence", "medium");
        context.put("algo_version", "test");
        context.put("config_hash", "hash");
        context.putArray("segments");
        context.putObject("state_snapshot");
        return new PrescriptionModelPlan(
                Zone.Z2,
                Zone.Z2,
                40,
                6200,
                false,
                List.of(),
                List.of(new PrescriptionModelPlan.Segment(
                        0,
                        SegmentType.JOG,
                        2400,
                        387,
                        145
                )),
                context
        );
    }
}
