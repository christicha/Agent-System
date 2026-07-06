package com.kama.jchatmind.service.impl;

import com.kama.jchatmind.service.AgentRunControlService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;

@Service
@RequiredArgsConstructor
public class RedisAgentRunControlService implements AgentRunControlService {

    private static final Duration CANCEL_TTL = Duration.ofMinutes(10);
    private static final Duration ACTIVE_TURN_TTL = Duration.ofMinutes(30);
    private static final DefaultRedisScript<Long> COMPARE_AND_DELETE_SCRIPT = new DefaultRedisScript<>(
            """
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            end
            return 0
            """,
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    @Override
    public boolean tryStartTurn(String chatSessionId, String turnId) {
        if (!StringUtils.hasText(chatSessionId) || !StringUtils.hasText(turnId)) {
            return false;
        }
        return Boolean.TRUE.equals(redisTemplate.opsForValue()
                .setIfAbsent(activeTurnKey(chatSessionId), turnId, ACTIVE_TURN_TTL));
    }

    @Override
    public boolean isTurnActive(String chatSessionId, String turnId) {
        if (!StringUtils.hasText(chatSessionId) || !StringUtils.hasText(turnId)) {
            return false;
        }
        return turnId.equals(redisTemplate.opsForValue().get(activeTurnKey(chatSessionId)));
    }

    @Override
    public void finishTurn(String chatSessionId, String turnId) {
        if (!StringUtils.hasText(chatSessionId) || !StringUtils.hasText(turnId)) {
            return;
        }
        Long deleted = redisTemplate.execute(
                COMPARE_AND_DELETE_SCRIPT,
                List.of(activeTurnKey(chatSessionId)),
                turnId
        );
        if (deleted != null && deleted > 0) {
            clearCancel(chatSessionId);
        }
    }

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

    private String activeTurnKey(String chatSessionId) {
        return "jchatmind:agent:active-turn:" + chatSessionId;
    }
}
