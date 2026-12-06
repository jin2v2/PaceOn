package com.isixs.paceon.api.auth.token;

import static com.isixs.paceon.api.AuthTestSupport.*;
import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.auth.config.AuthProperties;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

@EnabledIfEnvironmentVariable(named = "PACEON_TEST_REDIS_HOST", matches = ".+")
class RedisIntegrationTest {
    @Test void realRedisRoundTripHashTtlAndIndex() {
        String host = System.getenv("PACEON_TEST_REDIS_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("PACEON_TEST_REDIS_PORT", "6379"));
        var connection = new LettuceConnectionFactory(host, port);
        connection.afterPropertiesSet();
        connection.start();
        var redis = new StringRedisTemplate(connection);
        String prefix = "paceon:test:" + UUID.randomUUID();
        var config = new AuthProperties(properties().jwt(), new AuthProperties.Refresh(Duration.ofSeconds(30), prefix));
        Clock clock = Clock.systemUTC();
        var token = new RefreshTokenProvider(config, clock).issue();
        String sessionKey = prefix + ":refresh:session:" + token.sessionId();
        String indexKey = prefix + ":refresh:user:42:sessions";
        try {
            var store = new RefreshTokenStore(redis, new ObjectMapper().findAndRegisterModules(), config, clock);
            var session = new RefreshTokenStore.RefreshSession(42, "device", token.tokenHash(), token.expiresAt());
            store.save(token.sessionId(), session);
            assertThat(store.find(token.sessionId())).contains(session);
            assertThat(store.findSessionIds(42)).contains(token.sessionId());
            assertThat(redis.opsForValue().get(sessionKey)).doesNotContain(token.value()).contains(token.tokenHash());
            assertThat(redis.getExpire(sessionKey)).isBetween(1L, 30L);
        } finally {
            redis.delete(java.util.List.of(sessionKey, indexKey));
            connection.destroy();
        }
    }

    @Test void concurrentRotationAllowsOnlyOneUseOfOldToken() throws Exception {
        String host = System.getenv("PACEON_TEST_REDIS_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("PACEON_TEST_REDIS_PORT", "6379"));
        var connection = new LettuceConnectionFactory(host, port);
        connection.afterPropertiesSet();
        connection.start();
        var redis = new StringRedisTemplate(connection);
        String prefix = "paceon:test:" + UUID.randomUUID();
        var config = new AuthProperties(properties().jwt(), new AuthProperties.Refresh(Duration.ofSeconds(30), prefix));
        Clock clock = Clock.systemUTC();
        var provider = new RefreshTokenProvider(config, clock);
        var store = new RefreshTokenStore(redis, new ObjectMapper().findAndRegisterModules(), config, clock);
        var old = provider.issue();
        var legacy = provider.issue();
        var nextA = provider.issue();
        var nextB = provider.issue();
        var oldSession = new RefreshTokenStore.RefreshSession(42, "device", old.tokenHash(), old.expiresAt());
        var legacySession = new RefreshTokenStore.RefreshSession(42, "device", legacy.tokenHash(), legacy.expiresAt());
        var sessionA = new RefreshTokenStore.RefreshSession(42, "device", nextA.tokenHash(), nextA.expiresAt());
        var sessionB = new RefreshTokenStore.RefreshSession(42, "device", nextB.tokenHash(), nextB.expiresAt());
        String indexKey = prefix + ":refresh:user:42:sessions";
        try {
            store.replaceForDevice(42, "device", old.sessionId(), oldSession);
            store.save(legacy.sessionId(), legacySession);
            var barrier = new CyclicBarrier(2);
            var executor = Executors.newFixedThreadPool(2);
            try {
                var futures = List.of(
                        executor.submit(() -> { barrier.await(); return store.rotate(
                                old.sessionId(), old.tokenHash(), "device", 42, nextA.sessionId(), sessionA); }),
                        executor.submit(() -> { barrier.await(); return store.rotate(
                                old.sessionId(), old.tokenHash(), "device", 42, nextB.sessionId(), sessionB); }));
                List<Boolean> results = new ArrayList<>();
                for (var future : futures) results.add(future.get());
                assertThat(results).containsExactlyInAnyOrder(true, false);
            } finally {
                executor.shutdownNow();
            }
            assertThat(store.find(old.sessionId())).isEmpty();
            assertThat(store.find(legacy.sessionId())).isEmpty();
            Set<String> live = store.findSessionIds(42);
            assertThat(live).hasSize(1);
            String winner = live.iterator().next();
            assertThat(Set.of(nextA.sessionId(), nextB.sessionId())).contains(winner);
            String stored = redis.opsForValue().get(prefix + ":refresh:session:" + winner);
            assertThat(stored).doesNotContain(nextA.value(), nextB.value());
        } finally {
            redis.delete(List.of(prefix + ":refresh:session:" + old.sessionId(),
                    prefix + ":refresh:session:" + legacy.sessionId(),
                    prefix + ":refresh:session:" + nextA.sessionId(),
                    prefix + ":refresh:session:" + nextB.sessionId(), indexKey));
            connection.destroy();
        }
    }

    @Test void sameDeviceReplacementKeepsOtherDeviceSession() {
        String host = System.getenv("PACEON_TEST_REDIS_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("PACEON_TEST_REDIS_PORT", "6379"));
        var connection = new LettuceConnectionFactory(host, port);
        connection.afterPropertiesSet();
        connection.start();
        var redis = new StringRedisTemplate(connection);
        String prefix = "paceon:test:" + UUID.randomUUID();
        var config = new AuthProperties(properties().jwt(), new AuthProperties.Refresh(Duration.ofSeconds(30), prefix));
        Clock clock = Clock.systemUTC();
        var provider = new RefreshTokenProvider(config, clock);
        var store = new RefreshTokenStore(redis, new ObjectMapper().findAndRegisterModules(), config, clock);
        var first = provider.issue();
        var otherDevice = provider.issue();
        var replacement = provider.issue();
        String indexKey = prefix + ":refresh:user:42:sessions";
        try {
            store.replaceForDevice(42, "device-a", first.sessionId(),
                    new RefreshTokenStore.RefreshSession(42, "device-a", first.tokenHash(), first.expiresAt()));
            store.replaceForDevice(42, "device-b", otherDevice.sessionId(),
                    new RefreshTokenStore.RefreshSession(42, "device-b", otherDevice.tokenHash(), otherDevice.expiresAt()));
            store.replaceForDevice(42, "device-a", replacement.sessionId(),
                    new RefreshTokenStore.RefreshSession(42, "device-a", replacement.tokenHash(), replacement.expiresAt()));

            assertThat(store.find(first.sessionId())).isEmpty();
            assertThat(store.find(otherDevice.sessionId())).isPresent();
            assertThat(store.find(replacement.sessionId())).isPresent();
            assertThat(store.findSessionIds(42)).containsExactlyInAnyOrder(otherDevice.sessionId(), replacement.sessionId());
        } finally {
            redis.delete(List.of(prefix + ":refresh:session:" + first.sessionId(),
                    prefix + ":refresh:session:" + otherDevice.sessionId(),
                    prefix + ":refresh:session:" + replacement.sessionId(), indexKey));
            connection.destroy();
        }
    }

    @Test void logoutAtomicallyDeletesSessionAndIndexAndIsIdempotent() {
        String host = System.getenv("PACEON_TEST_REDIS_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("PACEON_TEST_REDIS_PORT", "6379"));
        var connection = new LettuceConnectionFactory(host, port);
        connection.afterPropertiesSet();
        connection.start();
        var redis = new StringRedisTemplate(connection);
        String prefix = "paceon:test:" + UUID.randomUUID();
        var config = new AuthProperties(properties().jwt(), new AuthProperties.Refresh(Duration.ofSeconds(30), prefix));
        Clock clock = Clock.systemUTC();
        var provider = new RefreshTokenProvider(config, clock);
        var store = new RefreshTokenStore(redis, new ObjectMapper().findAndRegisterModules(), config, clock);
        var token = provider.issue();
        String sessionKey = prefix + ":refresh:session:" + token.sessionId();
        String indexKey = prefix + ":refresh:user:42:sessions";
        try {
            store.replaceForDevice(42, "device", token.sessionId(),
                    new RefreshTokenStore.RefreshSession(42, "device", token.tokenHash(), token.expiresAt()));

            assertThat(store.logout(token.sessionId(), token.tokenHash(), "device", 42))
                    .isEqualTo(RefreshTokenStore.LogoutResult.DELETED);
            assertThat(redis.hasKey(sessionKey)).isFalse();
            assertThat(redis.opsForZSet().score(indexKey, token.sessionId())).isNull();
            assertThat(store.logout(token.sessionId(), token.tokenHash(), "device", 42))
                    .isEqualTo(RefreshTokenStore.LogoutResult.ABSENT);
        } finally {
            redis.delete(java.util.List.of(sessionKey, indexKey));
            connection.destroy();
        }
    }

    @Test void logoutRemovesOnlyCurrentUsersStaleIndexWhenSessionIsAbsent() {
        String host = System.getenv("PACEON_TEST_REDIS_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("PACEON_TEST_REDIS_PORT", "6379"));
        var connection = new LettuceConnectionFactory(host, port);
        connection.afterPropertiesSet();
        connection.start();
        var redis = new StringRedisTemplate(connection);
        String prefix = "paceon:test:" + UUID.randomUUID();
        var config = new AuthProperties(properties().jwt(), new AuthProperties.Refresh(Duration.ofSeconds(30), prefix));
        Clock clock = Clock.systemUTC();
        var provider = new RefreshTokenProvider(config, clock);
        var store = new RefreshTokenStore(redis, new ObjectMapper().findAndRegisterModules(), config, clock);
        var token = provider.issue();
        String sessionKey = prefix + ":refresh:session:" + token.sessionId();
        String currentUserIndex = prefix + ":refresh:user:42:sessions";
        String anotherUserIndex = prefix + ":refresh:user:99:sessions";
        double score = clock.instant().plusSeconds(30).toEpochMilli();
        try {
            redis.opsForZSet().add(currentUserIndex, token.sessionId(), score);
            redis.opsForZSet().add(anotherUserIndex, token.sessionId(), score);
            assertThat(redis.hasKey(sessionKey)).isFalse();

            assertThat(store.logout(token.sessionId(), token.tokenHash(), "device", 42))
                    .isEqualTo(RefreshTokenStore.LogoutResult.ABSENT);
            assertThat(redis.opsForZSet().score(currentUserIndex, token.sessionId())).isNull();
            assertThat(redis.opsForZSet().score(anotherUserIndex, token.sessionId())).isEqualTo(score);
            assertThat(redis.hasKey(sessionKey)).isFalse();
        } finally {
            redis.delete(java.util.List.of(sessionKey, currentUserIndex, anotherUserIndex));
            connection.destroy();
        }
    }

    @Test void logoutValidatesCredentialsBeforeTtlCheck() throws Exception {
        String host = System.getenv("PACEON_TEST_REDIS_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("PACEON_TEST_REDIS_PORT", "6379"));
        var connection = new LettuceConnectionFactory(host, port);
        connection.afterPropertiesSet();
        connection.start();
        var redis = new StringRedisTemplate(connection);
        String prefix = "paceon:test:" + UUID.randomUUID();
        var config = new AuthProperties(properties().jwt(), new AuthProperties.Refresh(Duration.ofSeconds(30), prefix));
        Clock clock = Clock.systemUTC();
        var mapper = new ObjectMapper().findAndRegisterModules();
        var provider = new RefreshTokenProvider(config, clock);
        var store = new RefreshTokenStore(redis, mapper, config, clock);
        var token = provider.issue();
        String sessionKey = prefix + ":refresh:session:" + token.sessionId();
        String indexKey = prefix + ":refresh:user:42:sessions";
        try {
            var session = new RefreshTokenStore.RefreshSession(42, "device", token.tokenHash(), token.expiresAt());
            // A persistent key gives the Lua script PTTL=-1 without relying on an expiring key race.
            redis.opsForValue().set(sessionKey, mapper.writeValueAsString(session));
            redis.opsForZSet().add(indexKey, token.sessionId(), token.expiresAt().toEpochMilli());

            assertThat(store.logout(token.sessionId(), "b".repeat(64), "device", 42))
                    .isEqualTo(RefreshTokenStore.LogoutResult.INVALID);
            assertThat(redis.hasKey(sessionKey)).isTrue();
            assertThat(redis.opsForZSet().score(indexKey, token.sessionId())).isNotNull();
        } finally {
            redis.delete(List.of(sessionKey, indexKey));
            connection.destroy();
        }
    }

    @Test void logoutMismatchDoesNotDeleteSessionOrOtherDevice() {
        String host = System.getenv("PACEON_TEST_REDIS_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("PACEON_TEST_REDIS_PORT", "6379"));
        var connection = new LettuceConnectionFactory(host, port);
        connection.afterPropertiesSet();
        connection.start();
        var redis = new StringRedisTemplate(connection);
        String prefix = "paceon:test:" + UUID.randomUUID();
        var config = new AuthProperties(properties().jwt(), new AuthProperties.Refresh(Duration.ofSeconds(30), prefix));
        Clock clock = Clock.systemUTC();
        var provider = new RefreshTokenProvider(config, clock);
        var store = new RefreshTokenStore(redis, new ObjectMapper().findAndRegisterModules(), config, clock);
        var current = provider.issue();
        var otherDevice = provider.issue();
        String indexKey = prefix + ":refresh:user:42:sessions";
        try {
            store.replaceForDevice(42, "device-a", current.sessionId(),
                    new RefreshTokenStore.RefreshSession(42, "device-a", current.tokenHash(), current.expiresAt()));
            store.replaceForDevice(42, "device-b", otherDevice.sessionId(),
                    new RefreshTokenStore.RefreshSession(42, "device-b", otherDevice.tokenHash(), otherDevice.expiresAt()));

            assertThat(store.logout(current.sessionId(), "b".repeat(64), "device-a", 42))
                    .isEqualTo(RefreshTokenStore.LogoutResult.INVALID);
            assertThat(store.find(current.sessionId())).isPresent();
            assertThat(store.logout(current.sessionId(), current.tokenHash(), "device-other", 42))
                    .isEqualTo(RefreshTokenStore.LogoutResult.INVALID);
            assertThat(store.logout(current.sessionId(), current.tokenHash(), "device-a", 99))
                    .isEqualTo(RefreshTokenStore.LogoutResult.INVALID);
            assertThat(store.find(current.sessionId())).isPresent();
            assertThat(store.find(otherDevice.sessionId())).isPresent();
        } finally {
            redis.delete(java.util.List.of(prefix + ":refresh:session:" + current.sessionId(),
                    prefix + ":refresh:session:" + otherDevice.sessionId(), indexKey));
            connection.destroy();
        }
    }

    @Test void revokeAllForUserRemovesOnlyThatUsersSessionsAndIndex() {
        String host = System.getenv("PACEON_TEST_REDIS_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("PACEON_TEST_REDIS_PORT", "6379"));
        var connection = new LettuceConnectionFactory(host, port);
        connection.afterPropertiesSet();
        connection.start();
        var redis = new StringRedisTemplate(connection);
        String prefix = "paceon:test:" + UUID.randomUUID();
        var config = new AuthProperties(properties().jwt(), new AuthProperties.Refresh(Duration.ofSeconds(30), prefix));
        Clock clock = Clock.systemUTC();
        var provider = new RefreshTokenProvider(config, clock);
        var store = new RefreshTokenStore(redis, new ObjectMapper().findAndRegisterModules(), config, clock);
        var userSessionA = provider.issue();
        var userSessionB = provider.issue();
        var otherUserSession = provider.issue();
        var stale = provider.issue();
        String userIndex = prefix + ":refresh:user:42:sessions";
        String otherIndex = prefix + ":refresh:user:99:sessions";
        List<String> keys = List.of(
                prefix + ":refresh:session:" + userSessionA.sessionId(),
                prefix + ":refresh:session:" + userSessionB.sessionId(),
                prefix + ":refresh:session:" + otherUserSession.sessionId(),
                userIndex, otherIndex);
        try {
            store.save(userSessionA.sessionId(), new RefreshTokenStore.RefreshSession(
                    42, "device-a", userSessionA.tokenHash(), userSessionA.expiresAt()));
            store.save(userSessionB.sessionId(), new RefreshTokenStore.RefreshSession(
                    42, "device-b", userSessionB.tokenHash(), userSessionB.expiresAt()));
            store.save(otherUserSession.sessionId(), new RefreshTokenStore.RefreshSession(
                    99, "device", otherUserSession.tokenHash(), otherUserSession.expiresAt()));
            redis.opsForZSet().add(userIndex, stale.sessionId(), stale.expiresAt().toEpochMilli());

            store.revokeAllForUser(42);

            assertThat(store.find(userSessionA.sessionId())).isEmpty();
            assertThat(store.find(userSessionB.sessionId())).isEmpty();
            assertThat(store.find(otherUserSession.sessionId())).isPresent();
            assertThat(redis.hasKey(userIndex)).isFalse();
            assertThat(redis.opsForZSet().score(otherIndex, otherUserSession.sessionId())).isNotNull();
        } finally {
            redis.delete(keys);
            connection.destroy();
        }
    }
}
