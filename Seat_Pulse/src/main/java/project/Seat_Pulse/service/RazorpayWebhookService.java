package project.Seat_Pulse.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

@Service
public class RazorpayWebhookService {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final String EVENT_KEY_PREFIX = "RZP_WEBHOOK_EVENT:";
    private static final Duration EVENT_TTL = Duration.ofHours(48);

    private final String webhookSecret;
    private final StringRedisTemplate redisTemplate;

    public RazorpayWebhookService(
            @Value("${razorpay.webhook.secret}") String webhookSecret,
            StringRedisTemplate redisTemplate) {
        this.webhookSecret = webhookSecret;
        this.redisTemplate = redisTemplate;
    }

    public boolean isSignatureValid(byte[] rawBody, String signatureHeader) {
        if (rawBody == null || signatureHeader == null || signatureHeader.isBlank()) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            SecretKeySpec keySpec = new SecretKeySpec(
                    webhookSecret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256);
            mac.init(keySpec);
            byte[] computed = mac.doFinal(rawBody);
            String computedHex = HexFormat.of().formatHex(computed);

            return MessageDigest.isEqual(
                    computedHex.toLowerCase().getBytes(StandardCharsets.UTF_8),
                    signatureHeader.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)
            );
        } catch (Exception ex) {
            return false;
        }
    }

    public boolean claimEventOnce(String eventId) {
        if (eventId == null || eventId.isBlank()) {
            return true;
        }
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(EVENT_KEY_PREFIX + eventId.trim(), "PROCESSED", EVENT_TTL);
        return Boolean.TRUE.equals(acquired);
    }

    public void releaseEventClaim(String eventId) {
        if (eventId != null && !eventId.isBlank()) {
            redisTemplate.delete(EVENT_KEY_PREFIX + eventId.trim());
        }
    }
}