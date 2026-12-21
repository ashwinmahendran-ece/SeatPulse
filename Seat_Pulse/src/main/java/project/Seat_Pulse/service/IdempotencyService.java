package project.Seat_Pulse.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Supplier;

@Service
public class IdempotencyService {

    private static final String KEY_PREFIX = "IDEMPOTENCY:";
    private static final String IN_PROGRESS_PREFIX = "IN_PROGRESS:";
    private static final String DONE_PREFIX = "DONE:";
    private static final Duration IN_PROGRESS_TTL = Duration.ofSeconds(60);
    private static final Duration COMPLETED_TTL = Duration.ofHours(24);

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
                String storedHash = existing.substring(IN_PROGRESS_PREFIX.length());
                if (!storedHash.equals(payloadHash)) {
                    throw new IdempotencyConflictException("Idempotency-Key in progress with a different payload.");
                }
                throw new IdempotencyConflictException("Request with this Idempotency-Key is already in progress.");
            }
        }

        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(redisKey, IN_PROGRESS_PREFIX + payloadHash, IN_PROGRESS_TTL);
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
                String current = redisTemplate.opsForValue().get(redisKey);
                if (current != null && current.startsWith(IN_PROGRESS_PREFIX)) {
                    redisTemplate.delete(redisKey);
                }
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