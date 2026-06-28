package com.kama.jchatmind.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

@Service
public class RedisJwtBlacklistService implements JwtBlacklistService {

    private final StringRedisTemplate redisTemplate;

    @Value("${auth.jwt.blacklist-key-prefix:jchatmind:auth:jwt:blacklist:}")
    private String keyPrefix;

    @Value("${auth.jwt.blacklist-grace-seconds:60}")
    private long graceSeconds;

    public RedisJwtBlacklistService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void blacklist(String token, long expiresAtEpochSecond) {
        long remainingSeconds = expiresAtEpochSecond - Instant.now().getEpochSecond();
        long ttlSeconds = Math.max(remainingSeconds + Math.max(graceSeconds, 1), 1);
        redisTemplate.opsForValue().set(key(token), "1", Duration.ofSeconds(ttlSeconds));
    }

    @Override
    public boolean isBlacklisted(String token) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(key(token)));
    }

    private String key(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] tokenDigest = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return keyPrefix + HexFormat.of().formatHex(tokenDigest);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to hash JWT for blacklist", e);
        }
    }
}
