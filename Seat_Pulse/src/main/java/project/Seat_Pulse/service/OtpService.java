package project.Seat_Pulse.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import project.Seat_Pulse.config.RateLimitConfig;

import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

@Service
public class OtpService {

    private final StringRedisTemplate redisTemplate;
    private final RateLimitConfig rateLimitConfig;
    private static final String OTP_VERIFY_PREFIX = "otp:verify:email:";
    private static final long OTP_VALIDITY_MINUTES = 2;

    public OtpService(StringRedisTemplate redisTemplate, RateLimitConfig rateLimitConfig) {
        this.redisTemplate = redisTemplate;
        this.rateLimitConfig = rateLimitConfig;
    }

    public String generateAndSaveOtp(String email) {
        String normalizedEmail = normalizeEmail(email);
        SecureRandom random = new SecureRandom();
        int otpValue = 100000 + random.nextInt(900000);
        String otp = String.valueOf(otpValue);

        String redisKey = OTP_VERIFY_PREFIX + normalizedEmail;

        redisTemplate.opsForValue().set(redisKey, otp, OTP_VALIDITY_MINUTES, TimeUnit.MINUTES);
        return otp;
    }

    public boolean verifyOtp(String email, String otp) {
        String normalizedEmail = normalizeEmail(email);
        if (!rateLimitConfig.allowOtpVerify(normalizedEmail)) {
            throw new IllegalStateException("Too many OTP verification attempts. Request a new OTP.");
        }

        boolean valid = otp != null && otp.equals(getSavedOtp(normalizedEmail));
        if (valid) {
            clearOtp(normalizedEmail);
            clearOtpVerifyCounter(normalizedEmail);
        }
        return valid;
    }

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }

    private String getSavedOtp(String normalizedEmail) {
        return redisTemplate.opsForValue().get(OTP_VERIFY_PREFIX + normalizedEmail);
    }

    private void clearOtp(String normalizedEmail) {
        redisTemplate.delete(OTP_VERIFY_PREFIX + normalizedEmail);
    }

    private void clearOtpVerifyCounter(String normalizedEmail) {
        redisTemplate.delete(OTP_VERIFY_PREFIX + normalizedEmail);
    }
}