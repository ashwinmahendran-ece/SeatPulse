package project.Seat_Pulse.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class IdempotencyService {

    private static final String KEY_PREFIX = "IDEMPOTENCY:";
    private static final String IN_PROGRESS_PREFIX = "IN_PROGRESS:";
    private static final String DONE_PREFIX = "DONE:";
    private static final Duration IN_PROGRESS_TTL = Duration.ofSeconds(60);
    private static final Duration COMPLETED_TTL = Duration.ofHours(24);

    private static final DefaultRedisScript<Long> RELEASE_IF_OWNER_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public IdempotencyService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public record IdempotencyOutcome(boolean replayed, String responseJson) {}

    public IdempotencyOutcome executeJson(
            String callerEmail,
            String operation,
            String idempotencyKey,
            String canonicalPayload,
            Supplier<Object> action) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return new IdempotencyOutcome(false, toJson(action.get()));
        }

        String normalizedEmail = callerEmail == null ? "anonymous" : callerEmail.trim().toLowerCase();
        String payloadHash = sha256(canonicalPayload);
        String redisKey = KEY_PREFIX + operation + ":" + normalizedEmail + ":" + idempotencyKey.trim();

        String existing = redisTemplate.opsForValue().get(redisKey);
        if (existing != null) {
            if (existing.startsWith(DONE_PREFIX)) {
                String rest = existing.substring(DONE_PREFIX.length());
                int sep = rest.indexOf('|');
                if (sep > 0) {
                    String storedHash = rest.substring(0, sep);
                    if (!storedHash.equals(payloadHash)) {
                        throw new IdempotencyConflictException("Idempotency-Key reused with a different payload.");
                    }
                    return new IdempotencyOutcome(true, rest.substring(sep + 1));
                }
            } else if (existing.startsWith(IN_PROGRESS_PREFIX)) {
                String rest = existing.substring(IN_PROGRESS_PREFIX.length());
                int sep = rest.indexOf('|');
                String storedHash = sep > 0 ? rest.substring(0, sep) : rest;
                if (!storedHash.equals(payloadHash)) {
                    throw new IdempotencyConflictException("Idempotency-Key in progress with a different payload.");
                }
                throw new IdempotencyConflictException("Request with this Idempotency-Key is already in progress.");
            }
        }

        String ownerToken = UUID.randomUUID().toString();
        String lockValue = IN_PROGRESS_PREFIX + payloadHash + "|" + ownerToken;

        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(redisKey, lockValue, IN_PROGRESS_TTL);
        if (!Boolean.TRUE.equals(acquired)) {
            throw new IdempotencyConflictException("Duplicate concurrent request for Idempotency-Key.");
        }

        boolean completed = false;
        try {
            String serialized = toJson(action.get());
            redisTemplate.opsForValue().set(
                    redisKey,
                    DONE_PREFIX + payloadHash + "|" + serialized,
                    COMPLETED_TTL
            );
            completed = true;
            return new IdempotencyOutcome(false, serialized);
        } finally {
            if (!completed) {
                redisTemplate.execute(RELEASE_IF_OWNER_SCRIPT, List.of(redisKey), lockValue);
            }
        }
    }

    private String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize idempotent response.", ex);
        }
    }

    private String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public static class IdempotencyConflictException extends RuntimeException {
        public IdempotencyConflictException(String message) {
            super(message);
        }
    }
}