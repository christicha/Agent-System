package com.kama.jchatmind.service.impl;

import com.kama.jchatmind.service.AgentRunControlService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;

@Service
@RequiredArgsConstructor
public class RedisAgentRunControlService implements AgentRunControlService {

    private static final Duration CANCEL_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;

    @Override
    public void requestCancel(String chatSessionId) {
        if (!StringUtils.hasText(chatSessionId)) {
            return;
        }
        redisTemplate.opsForValue().set(cancelKey(chatSessionId), "1", CANCEL_TTL);
    }

    @Override
    public boolean isCancelRequested(String chatSessionId) {
        if (!StringUtils.hasText(chatSessionId)) {
            return false;
        }
        return Boolean.TRUE.equals(redisTemplate.hasKey(cancelKey(chatSessionId)));
    }

    @Override
    public void clearCancel(String chatSessionId) {
        if (!StringUtils.hasText(chatSessionId)) {
            return;
        }
        redisTemplate.delete(cancelKey(chatSessionId));
    }

    private String cancelKey(String chatSessionId) {
        return "jchatmind:agent:cancel:" + chatSessionId;
    }
}
