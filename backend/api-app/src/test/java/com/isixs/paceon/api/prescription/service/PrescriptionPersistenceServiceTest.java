package com.isixs.paceon.api.prescription.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.isixs.paceon.api.prescription.client.PrescriptionModelPlan;
import com.isixs.paceon.api.prescription.repository.PrescriptionContextRegistrar;
import com.isixs.paceon.domain.prescription.entity.Prescription;
import com.isixs.paceon.domain.prescription.repository.PrescriptionRepository;
import com.isixs.paceon.domain.prescription.repository.PrescriptionSegmentRepository;
import com.isixs.paceon.domain.prescription.type.SegmentType;
import com.isixs.paceon.domain.prescription.type.Zone;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrescriptionPersistenceServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-22T00:00:00Z");

    @Mock PrescriptionRepository prescriptions;
    @Mock PrescriptionSegmentRepository segments;
    @Mock PrescriptionContextRegistrar contextRegistrar;
    private PrescriptionPersistenceService service;

    @BeforeEach
    void setUp() {
        service = new PrescriptionPersistenceService(
                prescriptions,
                segments,
                contextRegistrar,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void storesPlanAndRegistersExactModelContext() {
        doAnswer(invocation -> {
            Prescription prescription = invocation.getArgument(0, Prescription.class);
            ReflectionTestUtils.setField(prescription, "id", 501L);
            return prescription;
        }).when(prescriptions).saveAndFlush(any());
        when(segments.saveAllAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        PrescriptionModelPlan plan = plan();

        var result = service.save(42, plan, new PrescriptionRequestHashes(null, null));

        assertThat(result.prescriptionId()).isEqualTo(501L);
        assertThat(result.createdAt()).isEqualTo(NOW);
        assertThat(result.segments()).hasSize(1);
        verify(contextRegistrar).register(42, 501L, NOW, plan.modelContext());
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
