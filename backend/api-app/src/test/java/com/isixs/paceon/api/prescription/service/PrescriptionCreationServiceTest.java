package com.isixs.paceon.api.prescription.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.isixs.paceon.api.prescription.client.PrescriptionModelClient;
import com.isixs.paceon.api.prescription.client.PrescriptionModelException;
import com.isixs.paceon.api.prescription.client.PrescriptionModelPlan;
import com.isixs.paceon.api.prescription.client.PrescriptionModelRequest;
import com.isixs.paceon.api.prescription.dto.PrescriptionCreateRequest;
import com.isixs.paceon.api.prescription.dto.PrescriptionData;
import com.isixs.paceon.api.prescription.dto.PrescriptionSegmentData;
import com.isixs.paceon.api.prescription.exception.PrescriptionApiException;
import com.isixs.paceon.api.testrun.service.InitialTestReadiness;
import com.isixs.paceon.api.testrun.service.InitialTestReadinessService;
import com.isixs.paceon.domain.prescription.entity.Prescription;
import com.isixs.paceon.domain.prescription.repository.PrescriptionRepository;
import com.isixs.paceon.domain.prescription.repository.PrescriptionSegmentRepository;
import com.isixs.paceon.domain.prescription.type.SegmentType;
import com.isixs.paceon.domain.prescription.type.Zone;
import com.isixs.paceon.domain.runnerstate.entity.RunnerStateCurrent;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrescriptionCreationServiceTest {

    private static final Integer USER_ID = 42;
    private static final Instant NOW = Instant.parse("2026-09-22T00:00:00Z");

    @Mock UserRepository users;
    @Mock InitialTestReadinessService readinessService;
    @Mock PrescriptionRepository prescriptions;
    @Mock PrescriptionSegmentRepository segments;
    @Mock PrescriptionModelClient modelClient;
    @Mock PrescriptionPersistenceService persistence;
    private PrescriptionCreationService service;

    @BeforeEach
    void setUp() {
        service = new PrescriptionCreationService(
                users,
                readinessService,
                prescriptions,
                segments,
                modelClient,
                persistence
        );
    }

    @Test
    void sendsStoredProfileAndCanonicalRunnerStateToModel() {
        givenReadyInputs();
        PrescriptionModelPlan plan = plan(USER_ID);
        PrescriptionData expected = data();
        when(modelClient.build(any())).thenReturn(plan);
        when(persistence.save(any(), any(), any())).thenReturn(expected);

        PrescriptionData actual = service.create(USER_ID, "key-1", request());

        assertThat(actual).isSameAs(expected);
        ArgumentCaptor<PrescriptionModelRequest> captor = ArgumentCaptor.forClass(PrescriptionModelRequest.class);
        verify(modelClient).build(captor.capture());
        assertThat(captor.getValue().userId()).isEqualTo(USER_ID);
        assertThat(captor.getValue().profile().birthYear()).isEqualTo((short) 2000);
        assertThat(captor.getValue().runnerState()).containsEntry("vdot", 42.5);
        verify(persistence).save(org.mockito.ArgumentMatchers.eq(USER_ID),
                org.mockito.ArgumentMatchers.same(plan), any());
    }

    @Test
    void replaysStoredPrescriptionWithoutCallingModel() {
        PrescriptionRequestHashes hashes = PrescriptionRequestHashes.from(USER_ID, "same-key", request());
        Prescription existing = Prescription.create(
                USER_ID, Zone.Z2, Zone.Z2, (short) 40, 6200, false, List.of(),
                hashes.keyHash(), hashes.fingerprint(), NOW
        );
        ReflectionTestUtils.setField(existing, "id", 501L);
        var segment = com.isixs.paceon.domain.prescription.entity.PrescriptionSegment.create(
                501L, (short) 0, SegmentType.JOG, 2400, 387, (short) 145
        );
        when(prescriptions.findByUserIdAndIdempotencyKeyHash(USER_ID, hashes.keyHash()))
                .thenReturn(Optional.of(existing));
        when(segments.findByPrescriptionIdOrderBySegmentNoAsc(501L)).thenReturn(List.of(segment));
        when(users.findById(USER_ID)).thenReturn(Optional.of(readyUser()));

        PrescriptionData result = service.create(USER_ID, "same-key", request());

        assertThat(result.prescriptionId()).isEqualTo(501L);
        verifyNoInteractions(readinessService, modelClient, persistence);
    }

    @Test
    void rejectsSameIdempotencyKeyWithDifferentBody() {
        PrescriptionRequestHashes original = PrescriptionRequestHashes.from(USER_ID, "same-key", request());
        Prescription existing = Prescription.create(
                USER_ID, Zone.Z2, Zone.Z2, (short) 40, 6200, false, List.of(),
                original.keyHash(), original.fingerprint(), NOW
        );
        when(prescriptions.findByUserIdAndIdempotencyKeyHash(USER_ID, original.keyHash()))
                .thenReturn(Optional.of(existing));
        when(users.findById(USER_ID)).thenReturn(Optional.of(readyUser()));

        assertThatThrownBy(() -> service.create(
                USER_ID,
                "same-key",
                new PrescriptionCreateRequest(Zone.Z3, 40)
        )).isInstanceOfSatisfying(PrescriptionApiException.class,
                exception -> assertThat(exception.code()).isEqualTo("IDEMPOTENCY_KEY_CONFLICT"));

        verifyNoInteractions(modelClient, persistence);
    }

    @Test
    void rejectsIncompleteRunnerStateBeforeModelCall() {
        User user = readyUser();
        when(users.findById(USER_ID)).thenReturn(Optional.of(user));
        when(readinessService.inspect(USER_ID)).thenReturn(new InitialTestReadiness(
                Optional.empty(),
                Optional.empty(),
                false
        ));

        assertThatThrownBy(() -> service.create(USER_ID, null, request()))
                .isInstanceOfSatisfying(PrescriptionApiException.class,
                        exception -> assertThat(exception.code()).isEqualTo("RUNNER_STATE_NOT_READY"));

        verifyNoInteractions(modelClient, persistence);
    }

    @Test
    void mapsModelUnavailabilityToPublicServiceUnavailable() {
        givenReadyInputs();
        when(modelClient.build(any())).thenThrow(new PrescriptionModelException(
                503,
                "MODEL_BUSY",
                "internal detail"
        ));

        assertThatThrownBy(() -> service.create(USER_ID, null, request()))
                .isInstanceOfSatisfying(PrescriptionApiException.class, exception -> {
                    assertThat(exception.status().value()).isEqualTo(503);
                    assertThat(exception.code()).isEqualTo("MODEL_UNAVAILABLE");
                    assertThat(exception.getMessage()).doesNotContain("internal detail");
                });

        verify(persistence, never()).save(any(), any(), any());
    }

    private void givenReadyInputs() {
        RunnerStateCurrent state = org.mockito.Mockito.mock(RunnerStateCurrent.class);
        when(users.findById(USER_ID)).thenReturn(Optional.of(readyUser()));
        when(readinessService.inspect(USER_ID)).thenReturn(new InitialTestReadiness(
                Optional.empty(),
                Optional.of(state),
                true
        ));
        when(state.getStateJson()).thenReturn(runnerState());
    }

    private User readyUser() {
        User user = User.createGoogleUser("sub", NOW);
        user.completeProfile(
                "Runner",
                (short) 2000,
                new BigDecimal("170.0"),
                new BigDecimal("65.0"),
                true,
                NOW
        );
        return user;
    }

    private Map<String, Object> runnerState() {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("vdot", 42.5);
        state.put("hrmax", 190);
        state.put("longest_30d_km", 10.0);
        state.put("weekly_km_prev", 20.0);
        state.put("weekly_km_cur", 8.0);
        state.put("confidence", "medium");
        return state;
    }

    private PrescriptionCreateRequest request() {
        return new PrescriptionCreateRequest(Zone.Z2, 40);
    }

    private PrescriptionModelPlan plan(int userId) {
        ObjectNode context = new ObjectMapper().createObjectNode();
        context.put("user_id", Integer.toString(userId));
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
                List.of(new PrescriptionModelPlan.Segment(0, SegmentType.JOG, 2400, 387, 145)),
                context
        );
    }

    private PrescriptionData data() {
        return new PrescriptionData(
                501L,
                Zone.Z2,
                Zone.Z2,
                40,
                6200,
                false,
                List.of(),
                List.of(new PrescriptionSegmentData(0, SegmentType.JOG, 2400, 387, (short) 145)),
                NOW
        );
    }
}
