package com.kama.jchatmind.auth;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisJwtBlacklistServiceTest {

    @Test
    void blacklistExpiresAfterJwtExpiration() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        RedisJwtBlacklistService service = new RedisJwtBlacklistService(redisTemplate);
        ReflectionTestUtils.setField(service, "keyPrefix", "test:blacklist:");
        ReflectionTestUtils.setField(service, "graceSeconds", 60L);

        long jwtRemainingSeconds = 600;
        service.blacklist("token-value", Instant.now().getEpochSecond() + jwtRemainingSeconds);

        var keyCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        var ttlCaptor = org.mockito.ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).set(keyCaptor.capture(), eq("1"), ttlCaptor.capture());

        assertTrue(keyCaptor.getValue().startsWith("test:blacklist:"));
        assertEquals(64, keyCaptor.getValue().substring("test:blacklist:".length()).length());
        assertTrue(ttlCaptor.getValue().getSeconds() > jwtRemainingSeconds);
    }

    @Test
    void checksHashedTokenKey() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.hasKey(anyString())).thenReturn(true);

        RedisJwtBlacklistService service = new RedisJwtBlacklistService(redisTemplate);
        ReflectionTestUtils.setField(service, "keyPrefix", "test:blacklist:");

        assertTrue(service.isBlacklisted("token-value"));
        verify(redisTemplate).hasKey(anyString());
    }
}
