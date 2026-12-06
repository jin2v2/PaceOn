package com.isixs.paceon.api.running.idempotency;

import com.isixs.paceon.api.running.exception.RunApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RedisRunEventIdempotencyStoreTest {

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> values;

    private RedisRunEventIdempotencyStore store;

    @BeforeEach
    void setUp() {
        given(redis.opsForValue()).willReturn(values);
        store = new RedisRunEventIdempotencyStore(
                redis,
                "paceon:test:run-events:idempotency",
                Duration.ofHours(24)
        );
    }

    @Test
    void claimsNewRequestAsProcessing() {
        UUID runId = UUID.randomUUID();
        given(values.setIfAbsent(
                anyString(),
                eq("P:fingerprint-1"),
                eq(Duration.ofHours(24))
        )).willReturn(true);

        RunEventIdempotencyClaim claim = store.claim(
                1,
                runId,
                "request-1",
                "fingerprint-1",
                2
        );

        assertThat(claim.replay()).isFalse();
        assertThat(claim.acceptedCount()).isEqualTo(2);
        verify(values).setIfAbsent(
                anyString(),
                eq("P:fingerprint-1"),
                eq(Duration.ofHours(24))
        );
    }

    @Test
    void replaysCompletedRequestWithCachedCount() {
        given(values.setIfAbsent(anyString(), anyString(), eq(Duration.ofHours(24))))
                .willReturn(false);
        given(values.get(anyString())).willReturn("C:fingerprint-1:3");

        RunEventIdempotencyClaim claim = store.claim(
                1,
                UUID.randomUUID(),
                "request-1",
                "fingerprint-1",
                1
        );

        assertThat(claim.replay()).isTrue();
        assertThat(claim.acceptedCount()).isEqualTo(3);
    }

    @Test
    void rejectsSameKeyWithDifferentRequestBody() {
        given(values.setIfAbsent(anyString(), anyString(), eq(Duration.ofHours(24))))
                .willReturn(false);
        given(values.get(anyString())).willReturn("C:another-fingerprint:2");

        assertThatThrownBy(() -> store.claim(
                1,
                UUID.randomUUID(),
                "request-1",
                "fingerprint-1",
                2
        )).isInstanceOfSatisfying(RunApiException.class, exception ->
                assertThat(exception.getCode()).isEqualTo("IDEMPOTENCY_KEY_CONFLICT")
        );
    }

    @Test
    void reportsUnavailableWhenRedisCannotBeRead() {
        given(values.setIfAbsent(anyString(), anyString(), eq(Duration.ofHours(24))))
                .willThrow(new DataAccessResourceFailureException("redis unavailable"));

        assertThatThrownBy(() -> store.claim(
                1,
                UUID.randomUUID(),
                "request-1",
                "fingerprint-1",
                2
        )).isInstanceOfSatisfying(RunApiException.class, exception ->
                assertThat(exception.getCode()).isEqualTo("IDEMPOTENCY_STORAGE_UNAVAILABLE")
        );
    }

    @Test
    void atomicallyClaimsOnlyTheFirstConcurrentAttempt() {
        given(values.setIfAbsent(
                anyString(),
                eq("P:fingerprint-1"),
                eq(Duration.ofHours(24))
        )).willReturn(true, false);
        given(values.get(anyString())).willReturn("C:fingerprint-1:2");
        UUID runId = UUID.randomUUID();

        RunEventIdempotencyClaim first = store.claim(
                1,
                runId,
                "request-1",
                "fingerprint-1",
                2
        );
        RunEventIdempotencyClaim retry = store.claim(
                1,
                runId,
                "request-1",
                "fingerprint-1",
                2
        );

        assertThat(first.replay()).isFalse();
        assertThat(retry.replay()).isTrue();
        assertThat(retry.acceptedCount()).isEqualTo(2);
        verify(values, times(2)).setIfAbsent(
                anyString(),
                eq("P:fingerprint-1"),
                eq(Duration.ofHours(24))
        );
    }

    @Test
    void recoversMatchingProcessingClaimAfterDatabaseLockHandoff() {
        given(values.setIfAbsent(anyString(), anyString(), eq(Duration.ofHours(24))))
                .willReturn(false);
        given(values.get(anyString())).willReturn("P:fingerprint-1");

        RunEventIdempotencyClaim claim = store.claim(
                1,
                UUID.randomUUID(),
                "request-1",
                "fingerprint-1",
                2
        );

        assertThat(claim.replay()).isFalse();
        assertThat(claim.acceptedCount()).isEqualTo(2);
    }
}
