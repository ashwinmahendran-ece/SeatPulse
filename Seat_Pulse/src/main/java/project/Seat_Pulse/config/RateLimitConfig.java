package project.Seat_Pulse.config;

import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.RedisClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.time.Duration;

@Configuration
public class RateLimitConfig {

    @Value("${spring.data.redis.url}")
    private String redisUrl;

    private final StringRedisTemplate redisTemplate;

    public RateLimitConfig(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Bean
    public ProxyManager<byte[]> proxyManager(RedisConnectionFactory redisConnectionFactory) {
        LettuceConnectionFactory lettuceFactory = (LettuceConnectionFactory) redisConnectionFactory;
        RedisClient redisClient = RedisClient.create(redisUrl);

        return LettuceBasedProxyManager.builderFor(redisClient)

                .withExpirationStrategy(
                        io.github.bucket4j.distributed.ExpirationAfterWriteStrategy
                                .basedOnTimeForRefillingBucketUpToMax(Duration.ofMinutes(10))
                )
                .build();
    }

    public boolean allowOtpSend(String normalizedEmail, String clientIp) {
        String ipKey = "otp:send:ip:" + clientIp;
        String emailKey = "otp:send:email:" + normalizedEmail;
        return incrementWithinWindow(ipKey, 10, Duration.ofMinutes(15))
                && incrementWithinWindow(emailKey, 3, Duration.ofMinutes(15));
    }

    public boolean allowOtpVerify(String normalizedEmail) {
        String verifyKey = "otp:verify:email:" + normalizedEmail;
        return incrementWithinWindow(verifyKey, 5, Duration.ofMinutes(15));
    }

    private boolean incrementWithinWindow(String key, long maxAttempts, Duration ttl) {
        Long count = redisTemplate.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redisTemplate.expire(key, ttl);
        }
        return count != null && count <= maxAttempts;
    }
}