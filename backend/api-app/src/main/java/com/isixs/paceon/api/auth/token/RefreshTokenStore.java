package com.isixs.paceon.api.auth.token;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.auth.config.AuthProperties;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class RefreshTokenStore {
    private static final DefaultRedisScript<Long> ROTATE_SCRIPT = new DefaultRedisScript<>("""
            local old = redis.call('GET', KEYS[1])
            if not old then return 0 end
            local ok, session = pcall(cjson.decode, old)
            if not ok or type(session) ~= 'table' then return 0 end
            if session['token_hash'] ~= ARGV[1] then return 0 end
            if tostring(session['device_id']) ~= ARGV[2] then return 0 end
            if tonumber(session['user_id']) ~= tonumber(ARGV[3]) then return 0 end
            if redis.call('PTTL', KEYS[1]) <= 0 then return 0 end
            if redis.call('EXISTS', KEYS[3]) == 1 then return 0 end
            local members = redis.call('ZRANGE', KEYS[2], 0, -1)
            for _, sessionId in ipairs(members) do
                if sessionId ~= ARGV[4] then
                    local sessionKey = ARGV[9] .. sessionId
                    local raw = redis.call('GET', sessionKey)
                    if not raw then
                        redis.call('ZREM', KEYS[2], sessionId)
                    else
                        local memberOk, member = pcall(cjson.decode, raw)
                        if memberOk and type(member) == 'table'
                                and tostring(member['device_id']) == ARGV[2] then
                            redis.call('DEL', sessionKey)
                            redis.call('ZREM', KEYS[2], sessionId)
                        end
                    end
                end
            end
            redis.call('DEL', KEYS[1])
            redis.call('ZREM', KEYS[2], ARGV[4])
            redis.call('SET', KEYS[3], ARGV[5], 'PX', ARGV[6])
            redis.call('ZADD', KEYS[4], ARGV[7], ARGV[8])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> REPLACE_DEVICE_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[2]) == 1 then return 0 end
            local members = redis.call('ZRANGE', KEYS[1], 0, -1)
            for _, sessionId in ipairs(members) do
                if sessionId ~= ARGV[1] then
                    local sessionKey = ARGV[2] .. sessionId
                    local raw = redis.call('GET', sessionKey)
                    if not raw then
                        redis.call('ZREM', KEYS[1], sessionId)
                    else
                        local ok, session = pcall(cjson.decode, raw)
                        if ok and type(session) == 'table'
                                and tostring(session['device_id']) == ARGV[3] then
                            redis.call('DEL', sessionKey)
                            redis.call('ZREM', KEYS[1], sessionId)
                        end
                    end
                end
            end
            redis.call('SET', KEYS[2], ARGV[4], 'PX', ARGV[5])
            redis.call('ZADD', KEYS[1], ARGV[6], ARGV[1])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> LOGOUT_SCRIPT = new DefaultRedisScript<>("""
            local raw = redis.call('GET', KEYS[1])
            if not raw then
                redis.call('ZREM', KEYS[2], ARGV[4])
                return 0
            end
            local ok, session = pcall(cjson.decode, raw)
            if not ok or type(session) ~= 'table' then return -1 end
            if session['user_id'] == nil or tonumber(session['user_id']) ~= tonumber(ARGV[3])
                    or session['device_id'] == nil or tostring(session['device_id']) ~= ARGV[2]
                    or session['token_hash'] == nil or session['token_hash'] ~= ARGV[1] then
                return -1
            end
            if redis.call('PTTL', KEYS[1]) <= 0 then
                redis.call('DEL', KEYS[1])
                redis.call('ZREM', KEYS[2], ARGV[4])
                return 0
            end
            redis.call('DEL', KEYS[1])
            redis.call('ZREM', KEYS[2], ARGV[4])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> REVOKE_ALL_SCRIPT = new DefaultRedisScript<>("""
            local members = redis.call('ZRANGE', KEYS[1], 0, -1)
            for _, sessionId in ipairs(members) do
                local sessionKey = ARGV[1] .. sessionId
                local raw = redis.call('GET', sessionKey)
                if not raw then
                    redis.call('ZREM', KEYS[1], sessionId)
                else
                    local ok, session = pcall(cjson.decode, raw)
                    if ok and type(session) == 'table'
                            and session['user_id'] ~= nil
                            and tonumber(session['user_id']) == tonumber(ARGV[2]) then
                        redis.call('DEL', sessionKey)
                    end
                    redis.call('ZREM', KEYS[1], sessionId)
                end
            end
            redis.call('DEL', KEYS[1])
            return 1
            """, Long.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final AuthProperties properties;
    private final Clock clock;

    public RefreshTokenStore(StringRedisTemplate redis, ObjectMapper mapper, AuthProperties properties, Clock clock) {
        this.redis = redis;
        this.mapper = mapper;
        this.properties = properties;
        this.clock = clock;
    }

    public void save(String sessionId, RefreshSession session) {
        checkSessionId(sessionId);
        Duration remaining = Duration.between(clock.instant(), session.expiresAt());
        if (remaining.toMillis() < 1 || remaining.compareTo(properties.refresh().ttl()) > 0) {
            throw new IllegalArgumentException("Invalid refresh expiry");
        }
        String json;
        try { json = mapper.writeValueAsString(session); }
        catch (JsonProcessingException exception) { throw new ApiException(ErrorCode.INTERNAL_ERROR); }
        try {
            // Index first: failure can leave a stale index member, never an intentionally unindexed session.
            // No Lua/rotation here; these commands are NOT an atomic transaction.
            redis.opsForZSet().addIfAbsent(indexKey(session.userId()), sessionId, session.expiresAt().toEpochMilli());
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(sessionKey(sessionId), json, remaining))) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR);
            }
        } catch (DataAccessException exception) { throw new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE); }
    }

    public boolean rotate(String oldSessionId, String expectedTokenHash, String expectedDeviceId, int userId,
                          String newSessionId, RefreshSession newSession) {
        checkSessionId(oldSessionId);
        checkSessionId(newSessionId);
        if (expectedTokenHash == null || !expectedTokenHash.matches("[0-9a-f]{64}")
                || expectedDeviceId == null || expectedDeviceId.isBlank() || userId <= 0
                || newSession.userId() != userId || !newSession.deviceId().equals(expectedDeviceId)) {
            throw new IllegalArgumentException("Invalid refresh rotation");
        }
        String json = writeSession(newSession);
        Duration remaining = remaining(newSession.expiresAt());
        try {
            Long result = redis.execute(ROTATE_SCRIPT,
                    java.util.List.of(sessionKey(oldSessionId), indexKey(userId), sessionKey(newSessionId), indexKey(userId)),
                    expectedTokenHash, expectedDeviceId, Integer.toString(userId), oldSessionId, json,
                    Long.toString(remaining.toMillis()), Long.toString(newSession.expiresAt().toEpochMilli()), newSessionId,
                    properties.refresh().keyPrefix() + ":refresh:session:");
            return Long.valueOf(1L).equals(result);
        } catch (DataAccessException exception) {
            throw new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE);
        }
    }

    public void replaceForDevice(int userId, String deviceId, String newSessionId, RefreshSession newSession) {
        checkSessionId(newSessionId);
        if (userId <= 0 || deviceId == null || deviceId.isBlank() || newSession.userId() != userId
                || !newSession.deviceId().equals(deviceId)) {
            throw new IllegalArgumentException("Invalid refresh replacement");
        }
        String json = writeSession(newSession);
        Duration remaining = remaining(newSession.expiresAt());
        try {
            Long result = redis.execute(REPLACE_DEVICE_SCRIPT,
                    java.util.List.of(indexKey(userId), sessionKey(newSessionId)),
                    newSessionId, properties.refresh().keyPrefix() + ":refresh:session:", deviceId, json,
                    Long.toString(remaining.toMillis()), Long.toString(newSession.expiresAt().toEpochMilli()));
            if (!Long.valueOf(1L).equals(result)) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR);
            }
        } catch (DataAccessException exception) {
            throw new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE);
        }
    }

    public LogoutResult logout(String sessionId, String expectedTokenHash, String expectedDeviceId, int userId) {
        checkSessionId(sessionId);
        if (expectedTokenHash == null || !expectedTokenHash.matches("[0-9a-f]{64}")
                || expectedDeviceId == null || expectedDeviceId.isBlank() || userId <= 0) {
            throw new IllegalArgumentException("Invalid logout request");
        }
        try {
            Long result = redis.execute(LOGOUT_SCRIPT,
                    java.util.List.of(sessionKey(sessionId), indexKey(userId)),
                    expectedTokenHash, expectedDeviceId, Integer.toString(userId), sessionId);
            if (Long.valueOf(1L).equals(result)) return LogoutResult.DELETED;
            if (Long.valueOf(0L).equals(result)) return LogoutResult.ABSENT;
            if (Long.valueOf(-1L).equals(result)) return LogoutResult.INVALID;
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        } catch (DataAccessException exception) {
            throw new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE);
        }
    }

    public void revokeAllForUser(int userId) {
        if (userId <= 0) { throw new IllegalArgumentException("Positive internal user ID required"); }
        try {
            redis.execute(REVOKE_ALL_SCRIPT,
                    java.util.List.of(indexKey(userId)),
                    properties.refresh().keyPrefix() + ":refresh:session:", Integer.toString(userId));
        } catch (DataAccessException exception) {
            throw new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE);
        }
    }

    public Optional<RefreshSession> find(String sessionId) {
        checkSessionId(sessionId);
        try {
            String json = redis.opsForValue().get(sessionKey(sessionId));
            if (json == null) { return Optional.empty(); }
            RefreshSession session = mapper.readValue(json, RefreshSession.class);
            return session.expiresAt().isAfter(clock.instant()) ? Optional.of(session) : Optional.empty();
        } catch (DataAccessException exception) { throw new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE); }
        catch (JsonProcessingException exception) { throw new ApiException(ErrorCode.INTERNAL_ERROR); }
    }

    public Set<String> findSessionIds(int userId) {
        if (userId <= 0) { throw new IllegalArgumentException("Positive internal user ID required"); }
        try {
            String key = indexKey(userId);
            redis.opsForZSet().removeRangeByScore(key, Double.NEGATIVE_INFINITY, clock.instant().toEpochMilli());
            Set<String> candidates = redis.opsForZSet().range(key, 0, -1);
            if (candidates == null) { return Set.of(); }
            Set<String> live = new LinkedHashSet<>();
            for (String sessionId : candidates) {
                find(sessionId).filter(session -> session.userId() == userId).ifPresent(session -> live.add(sessionId));
            }
            return Set.copyOf(live);
        } catch (DataAccessException exception) { throw new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE); }
    }

    private String sessionKey(String sessionId) { return properties.refresh().keyPrefix() + ":refresh:session:" + sessionId; }
    private String indexKey(int userId) { return properties.refresh().keyPrefix() + ":refresh:user:" + userId + ":sessions"; }

    private static void checkSessionId(String sessionId) {
        if (sessionId == null || !UUID.fromString(sessionId).toString().equals(sessionId)) {
            throw new IllegalArgumentException("Canonical session UUID required");
        }
    }

    private String writeSession(RefreshSession session) {
        try {
            return mapper.writeValueAsString(session);
        } catch (JsonProcessingException exception) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
    }

    private Duration remaining(Instant expiresAt) {
        Duration remaining = Duration.between(clock.instant(), expiresAt);
        if (remaining.toMillis() < 1 || remaining.compareTo(properties.refresh().ttl()) > 0) {
            throw new IllegalArgumentException("Invalid refresh expiry");
        }
        return remaining;
    }

    public record RefreshSession(@JsonProperty("user_id") int userId,
                                 @JsonProperty("device_id") String deviceId,
                                 @JsonProperty("token_hash") String tokenHash,
                                 @JsonProperty("expires_at") Instant expiresAt) {
        public RefreshSession {
            if (userId <= 0 || deviceId == null || deviceId.isBlank() || deviceId.length() > 100
                    || tokenHash == null || !tokenHash.matches("[0-9a-f]{64}") || expiresAt == null) {
                throw new IllegalArgumentException("Invalid refresh session");
            }
        }
        @Override public String toString() { return "RefreshSession[credentials redacted]"; }
    }

    public enum LogoutResult { DELETED, ABSENT, INVALID }
}
