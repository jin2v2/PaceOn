package com.isixs.paceon.api.prescription.service;

import com.isixs.paceon.api.prescription.exception.PrescriptionApiException;
import com.isixs.paceon.domain.prescription.entity.Prescription;
import com.isixs.paceon.domain.prescription.entity.PrescriptionSegment;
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

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrescriptionQueryServiceTest {

    private static final Integer USER_ID = 42;
    private static final Long PRESCRIPTION_ID = 501L;
    private static final Instant CREATED_AT = Instant.parse("2026-09-22T00:00:00Z");

    @Mock PrescriptionRepository prescriptions;
    @Mock PrescriptionSegmentRepository segments;
    private PrescriptionQueryService service;

    @BeforeEach
    void setUp() {
        service = new PrescriptionQueryService(prescriptions, segments);
    }

    @Test
    void returnsOwnedPrescriptionWithSegmentsInStoredOrder() {
        var prescription = prescription();
        var warmup = PrescriptionSegment.create(
                PRESCRIPTION_ID, (short) 0, SegmentType.WU, 300, 420, (short) 130
        );
        var jog = PrescriptionSegment.create(
                PRESCRIPTION_ID, (short) 1, SegmentType.JOG, 2_100, 387, (short) 145
        );
        when(prescriptions.findByIdAndUserId(PRESCRIPTION_ID, USER_ID))
                .thenReturn(Optional.of(prescription));
        when(segments.findByPrescriptionIdOrderBySegmentNoAsc(PRESCRIPTION_ID))
                .thenReturn(List.of(warmup, jog));

        var result = service.get(USER_ID, PRESCRIPTION_ID);

        assertThat(result.prescriptionId()).isEqualTo(PRESCRIPTION_ID);
        assertThat(result.requestedZone()).isEqualTo(Zone.Z2);
        assertThat(result.segments()).extracting(segment -> segment.segmentNo())
                .containsExactly(0, 1);
        assertThat(result.createdAt()).isEqualTo(CREATED_AT);
    }

    @Test
    void missingOrForeignPrescriptionUsesSameNotFoundError() {
        when(prescriptions.findByIdAndUserId(PRESCRIPTION_ID, USER_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(USER_ID, PRESCRIPTION_ID))
                .isInstanceOfSatisfying(PrescriptionApiException.class, exception -> {
                    assertThat(exception.status().value()).isEqualTo(404);
                    assertThat(exception.code()).isEqualTo("PRESCRIPTION_NOT_FOUND");
                });

        verifyNoInteractions(segments);
    }

    @Test
    void rejectsNonPositivePrescriptionIdBeforeQuery() {
        assertThatThrownBy(() -> service.get(USER_ID, 0L))
                .isInstanceOfSatisfying(PrescriptionApiException.class, exception -> {
                    assertThat(exception.status().value()).isEqualTo(400);
                    assertThat(exception.code()).isEqualTo("INVALID_REQUEST");
                });

        verifyNoInteractions(prescriptions, segments);
    }

    @Test
    void reportsStoredPrescriptionWithoutSegmentsAsInconsistent() {
        when(prescriptions.findByIdAndUserId(PRESCRIPTION_ID, USER_ID))
                .thenReturn(Optional.of(prescription()));
        when(segments.findByPrescriptionIdOrderBySegmentNoAsc(PRESCRIPTION_ID))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.get(USER_ID, PRESCRIPTION_ID))
                .isInstanceOfSatisfying(PrescriptionApiException.class, exception -> {
                    assertThat(exception.status().value()).isEqualTo(500);
                    assertThat(exception.code()).isEqualTo("PRESCRIPTION_DATA_INCONSISTENT");
                });
    }

    @Test
    void scopesRepositoryLookupToCurrentUser() {
        when(prescriptions.findByIdAndUserId(PRESCRIPTION_ID, USER_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(USER_ID, PRESCRIPTION_ID))
                .isInstanceOf(PrescriptionApiException.class);

        verify(prescriptions).findByIdAndUserId(PRESCRIPTION_ID, USER_ID);
    }

    private Prescription prescription() {
        var prescription = Prescription.create(
                USER_ID,
                Zone.Z2,
                Zone.Z2,
                (short) 40,
                6_200,
                false,
                List.of(),
                null,
                null,
                CREATED_AT
        );
        ReflectionTestUtils.setField(prescription, "id", PRESCRIPTION_ID);
        return prescription;
    }
}
