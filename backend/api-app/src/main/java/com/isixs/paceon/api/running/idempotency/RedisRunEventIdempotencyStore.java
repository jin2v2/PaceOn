package com.isixs.paceon.api.running.idempotency;

import com.isixs.paceon.api.running.exception.RunApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

@Component
public class RedisRunEventIdempotencyStore implements RunEventIdempotencyStore {

    private static final String PROCESSING = "P";
    private static final String COMPLETED = "C";

    private final StringRedisTemplate redis;
    private final String keyPrefix;
    private final Duration ttl;

    public RedisRunEventIdempotencyStore(
            StringRedisTemplate redis,
            @Value("${paceon.running.idempotency-key-prefix}") String keyPrefix,
            @Value("${paceon.running.idempotency-ttl:24h}") Duration ttl
    ) {
        if (keyPrefix == null || keyPrefix.isBlank()) {
            throw new IllegalArgumentException("Idempotency key prefix is required");
        }
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("Idempotency TTL must be positive");
        }
        this.redis = redis;
        this.keyPrefix = keyPrefix;
        this.ttl = ttl;
    }

    @Override
    public RunEventIdempotencyClaim claim(
            Integer userId,
            UUID runId,
            String idempotencyKey,
            String requestFingerprint,
            int acceptedCount
    ) {
        try {
            String redisKey = redisKey(userId, runId, idempotencyKey);
            String processingValue = processingValue(requestFingerprint);
            Boolean acquired = redis.opsForValue().setIfAbsent(
                    redisKey,
                    processingValue,
                    ttl
            );
            if (Boolean.TRUE.equals(acquired)) {
                return RunEventIdempotencyClaim.proceed(acceptedCount);
            }
            if (acquired == null) {
                throw RunApiException.idempotencyUnavailable(
                        new IllegalStateException("Redis did not return a claim result")
                );
            }

            String stored = redis.opsForValue().get(redisKey);
            if (stored == null) {
                throw RunApiException.idempotencyUnavailable(
                        new IllegalStateException("Idempotency claim disappeared")
                );
            }
            StoredRequest parsed = parse(stored);
            if (!parsed.fingerprint().equals(requestFingerprint)) {
                throw RunApiException.idempotencyConflict();
            }
            if (parsed.completed()) {
                return RunEventIdempotencyClaim.replay(parsed.acceptedCount());
            }

            // RunPhoneEventService가 같은 run_sessions 행을 먼저 비관적 잠금하므로
            // 여기서 확인되는 동일 요청의 PROCESSING 값은 동시 실행이 아니라
            // 이전 시도의 커밋 후 Redis 완료 처리 실패를 복구하는 경우다.
            return RunEventIdempotencyClaim.proceed(acceptedCount);
        } catch (DataAccessException exception) {
            throw RunApiException.idempotencyUnavailable(exception);
        }
    }

    @Override
    public void complete(
            Integer userId,
            UUID runId,
            String idempotencyKey,
            String requestFingerprint,
            int acceptedCount
    ) {
        try {
            redis.opsForValue().set(
                    redisKey(userId, runId, idempotencyKey),
                    completedValue(requestFingerprint, acceptedCount),
                    ttl
            );
        } catch (DataAccessException exception) {
            throw RunApiException.idempotencyUnavailable(exception);
        }
    }

    @Override
    public void release(
            Integer userId,
            UUID runId,
            String idempotencyKey,
            String requestFingerprint
    ) {
        try {
            String redisKey = redisKey(userId, runId, idempotencyKey);
            String stored = redis.opsForValue().get(redisKey);
            if (processingValue(requestFingerprint).equals(stored)) {
                redis.delete(redisKey);
            }
        } catch (DataAccessException exception) {
            throw RunApiException.idempotencyUnavailable(exception);
        }
    }

    private StoredRequest parse(String stored) {
        String[] parts = stored.split(":", 3);
        if (parts.length == 2 && PROCESSING.equals(parts[0])) {
            return new StoredRequest(false, parts[1], 0);
        }
        if (parts.length == 3 && COMPLETED.equals(parts[0])) {
            try {
                return new StoredRequest(true, parts[1], Integer.parseInt(parts[2]));
            } catch (NumberFormatException exception) {
                throw RunApiException.idempotencyUnavailable(exception);
            }
        }
        throw RunApiException.idempotencyUnavailable(
                new IllegalStateException("Invalid idempotency record")
        );
    }

    private String redisKey(Integer userId, UUID runId, String idempotencyKey) {
        return keyPrefix
                + ":" + userId
                + ":" + runId
                + ":" + sha256(idempotencyKey);
    }

    private String processingValue(String fingerprint) {
        return PROCESSING + ":" + fingerprint;
    }

    private String completedValue(String fingerprint, int acceptedCount) {
        return COMPLETED + ":" + fingerprint + ":" + acceptedCount;
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8))
            );
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record StoredRequest(
            boolean completed,
            String fingerprint,
            int acceptedCount
    ) {
    }
}
