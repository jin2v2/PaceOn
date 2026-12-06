package com.isixs.paceon.api.auth.token;

import static com.isixs.paceon.api.AuthTestSupport.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.common.exception.ApiException;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.*;

class RefreshTokenTest {
    private final RefreshTokenProvider provider = new RefreshTokenProvider(properties(), CLOCK);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    @SuppressWarnings("unchecked")
    private final ZSetOperations<String, String> indexes = mock(ZSetOperations.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final RefreshTokenStore store = new RefreshTokenStore(redis, mapper, properties(), CLOCK);

    @BeforeEach void setUp() {
        when(redis.opsForValue()).thenReturn(values);
        when(redis.opsForZSet()).thenReturn(indexes);
    }

    @Test void usesRandom256BitSecretsAndConfiguredTtl() {
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            var token = provider.issue();
            String[] parts = token.value().split("\\.");
            assertThat(parts).hasSize(2);
            assertThat(UUID.fromString(parts[0]).toString()).isEqualTo(token.sessionId());
            assertThat(Base64.getUrlDecoder().decode(parts[1])).hasSize(32);
            assertThat(token.tokenHash()).matches("[0-9a-f]{64}").isEqualTo(provider.hash(token.value()));
            assertThat(token.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(14)));
            assertThat(token.toString()).doesNotContain(token.value(), token.tokenHash());
            tokens.add(token.value());
        }
        assertThat(tokens).hasSize(100);
        assertThat(provider.hash("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        var custom = new com.isixs.paceon.api.auth.config.AuthProperties(properties().jwt(),
                new com.isixs.paceon.api.auth.config.AuthProperties.Refresh(Duration.ofHours(1), "test"));
        assertThat(new RefreshTokenProvider(custom, CLOCK).issue().expiresAt()).isEqualTo(NOW.plusSeconds(3600));
    }

    @Test void parsesOnlyProviderRefreshTokenFormatWithoutRetainingRawToken() {
        var issued = provider.issue();

        var parsed = provider.parse(issued.value());

        assertThat(parsed.sessionId()).isEqualTo(issued.sessionId());
        assertThat(parsed.tokenHash()).isEqualTo(issued.tokenHash());
        assertThat(parsed.toString()).doesNotContain(issued.value(), issued.tokenHash());
        assertThatThrownBy(() -> provider.parse("malformed-refresh-token"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid refresh token");
    }

    @Test void storesHashWithTtlAndReadsSessionAndUserIndex() throws Exception {
        var token = provider.issue();
        var session = new RefreshTokenStore.RefreshSession(42, "device", token.tokenHash(), token.expiresAt());
        String key = "paceon:test:auth:refresh:session:" + token.sessionId();
        String index = "paceon:test:auth:refresh:user:42:sessions";
        when(values.setIfAbsent(eq(key), anyString(), eq(Duration.ofDays(14)))).thenReturn(true);
        store.save(token.sessionId(), session);
        var json = ArgumentCaptor.forClass(String.class);
        verify(values).setIfAbsent(eq(key), json.capture(), eq(Duration.ofDays(14)));
        assertThat(json.getValue()).doesNotContain(token.value()).contains("user_id", "device_id", "token_hash", "expires_at");
        verify(indexes).addIfAbsent(eq(index), eq(token.sessionId()), eq((double) token.expiresAt().toEpochMilli()));
        when(values.get(key)).thenReturn(json.getValue());
        when(indexes.range(index, 0, -1)).thenReturn(Set.of(token.sessionId()));
        assertThat(store.find(token.sessionId())).contains(session);
        assertThat(store.findSessionIds(42)).containsExactly(token.sessionId());
        verify(indexes).removeRangeByScore(index, Double.NEGATIVE_INFINITY, NOW.toEpochMilli());
        when(values.get(key)).thenReturn(null);
        assertThat(store.find(token.sessionId())).isEmpty();
        assertThat(store.findSessionIds(42)).isEmpty();
    }

    @Test void failuresAndCollisionsNeverReportSuccess() {
        var token = provider.issue();
        var session = new RefreshTokenStore.RefreshSession(42, "device", token.tokenHash(), token.expiresAt());
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        assertThatThrownBy(() -> store.save(token.sessionId(), session)).isInstanceOf(ApiException.class);
        when(indexes.addIfAbsent(anyString(), anyString(), anyDouble())).thenThrow(new RedisConnectionFailureException("offline"));
        assertThatThrownBy(() -> store.save(token.sessionId(), session)).isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(com.isixs.paceon.api.common.exception.ErrorCode.AUTH_STORAGE_UNAVAILABLE);
    }

    @Test void doesNotReturnExpiredOrAnotherUsersSession() throws Exception {
        var token = provider.issue();
        String key = "paceon:test:auth:refresh:session:" + token.sessionId();
        when(values.get(key)).thenReturn(mapper.writeValueAsString(
                new RefreshTokenStore.RefreshSession(42, "device", token.tokenHash(), NOW)));
        assertThat(store.find(token.sessionId())).isEmpty();
        when(values.get(key)).thenReturn(mapper.writeValueAsString(
                new RefreshTokenStore.RefreshSession(99, "device", token.tokenHash(), token.expiresAt())));
        when(indexes.range(anyString(), eq(0L), eq(-1L))).thenReturn(Set.of(token.sessionId()));
        assertThat(store.findSessionIds(42)).isEmpty();
    }
}
