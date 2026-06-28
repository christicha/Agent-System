package com.kama.jchatmind.agent.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Component
@Slf4j
public class RedisConversationContextCache implements ConversationContextCache {

    private static final String APPEND_SCRIPT = """
            if redis.call('EXISTS', KEYS[2]) == 0 then
                return 0
            end
            redis.call('RPUSH', KEYS[1], ARGV[1], ARGV[2])
            redis.call('LTRIM', KEYS[1], -tonumber(ARGV[3]), -1)
            redis.call('EXPIRE', KEYS[1], tonumber(ARGV[4]))
            redis.call('EXPIRE', KEYS[2], tonumber(ARGV[4]))
            return 1
            """;

    private static final String REPLACE_SCRIPT = """
            redis.call('DEL', KEYS[1])
            for index = 1, #ARGV - 2 do
                redis.call('RPUSH', KEYS[1], ARGV[index])
            end
            local maxSize = tonumber(ARGV[#ARGV - 1])
            local ttl = tonumber(ARGV[#ARGV])
            redis.call('LTRIM', KEYS[1], -maxSize, -1)
            redis.call('SET', KEYS[2], '1', 'EX', ttl)
            if redis.call('LLEN', KEYS[1]) > 0 then
                redis.call('EXPIRE', KEYS[1], ttl)
            end
            return 1
            """;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Value("${chat.context-cache.key-prefix:jchatmind:context:}")
    private String keyPrefix;

    @Value("${chat.context-cache.max-messages:20}")
    private int maxCachedMessages;

    @Value("${chat.context-cache.ttl-seconds:86400}")
    private long ttlSeconds;

    public RedisConversationContextCache(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<List<Message>> get(String sessionId, int maxMessages) {
        try {
            if (!Boolean.TRUE.equals(redisTemplate.hasKey(markerKey(sessionId)))) {
                return Optional.empty();
            }
            int limit = normalizeLimit(maxMessages);
            List<String> values = redisTemplate.opsForList()
                    .range(dataKey(sessionId), -limit, -1);
            List<Message> messages = new ArrayList<>();
            if (values != null) {
                for (String value : values) {
                    CachedContextMessage cached = objectMapper.readValue(
                            value,
                            CachedContextMessage.class
                    );
                    if (!StringUtils.hasText(cached.getContent())) {
                        continue;
                    }
                    if ("user".equals(cached.getRole())) {
                        messages.add(new UserMessage(cached.getContent()));
                    } else if ("assistant".equals(cached.getRole())) {
                        messages.add(new AssistantMessage(cached.getContent()));
                    }
                }
            }
            refreshTtl(sessionId);
            return Optional.of(messages);
        } catch (Exception e) {
            log.warn("Invalid Redis conversation context; evicting sessionId={}", sessionId, e);
            evict(sessionId);
            return Optional.empty();
        }
    }

    @Override
    public void replace(String sessionId, List<Message> messages) {
        try {
            int limit = normalizeLimit(maxCachedMessages);
            List<String> args = new ArrayList<>();
            int start = Math.max(0, messages.size() - limit);
            for (Message message : messages.subList(start, messages.size())) {
                CachedContextMessage cached = toCachedMessage(message);
                if (cached != null) {
                    args.add(objectMapper.writeValueAsString(cached));
                }
            }
            args.add(String.valueOf(limit));
            args.add(String.valueOf(normalizeTtlSeconds()));
            redisTemplate.execute(
                    new DefaultRedisScript<>(REPLACE_SCRIPT, Long.class),
                    List.of(dataKey(sessionId), markerKey(sessionId)),
                    args.toArray()
            );
        } catch (Exception e) {
            log.warn("Failed to populate Redis conversation context: sessionId={}", sessionId, e);
        }
    }

    @Override
    public void appendCompletedTurn(String sessionId, String userInput, String finalAnswer) {
        if (!StringUtils.hasText(userInput) || !StringUtils.hasText(finalAnswer)) {
            return;
        }
        try {
            String userJson = objectMapper.writeValueAsString(
                    new CachedContextMessage("user", userInput)
            );
            String answerJson = objectMapper.writeValueAsString(
                    new CachedContextMessage("assistant", finalAnswer)
            );
            redisTemplate.execute(
                    new DefaultRedisScript<>(APPEND_SCRIPT, Long.class),
                    List.of(dataKey(sessionId), markerKey(sessionId)),
                    userJson,
                    answerJson,
                    String.valueOf(normalizeLimit(maxCachedMessages)),
                    String.valueOf(normalizeTtlSeconds())
            );
        } catch (Exception e) {
            log.warn("Failed to append completed turn to Redis: sessionId={}", sessionId, e);
        }
    }

    @Override
    public void evict(String sessionId) {
        try {
            redisTemplate.delete(List.of(dataKey(sessionId), markerKey(sessionId)));
        } catch (Exception e) {
            log.warn("Failed to evict Redis conversation context: sessionId={}", sessionId, e);
        }
    }

    private CachedContextMessage toCachedMessage(Message message) {
        if (!StringUtils.hasText(message.getText())) {
            return null;
        }
        if (message instanceof UserMessage) {
            return new CachedContextMessage("user", message.getText());
        }
        if (message instanceof AssistantMessage) {
            return new CachedContextMessage("assistant", message.getText());
        }
        return null;
    }

    private void refreshTtl(String sessionId) {
        Duration ttl = Duration.ofSeconds(normalizeTtlSeconds());
        redisTemplate.expire(markerKey(sessionId), ttl);
        redisTemplate.expire(dataKey(sessionId), ttl);
    }

    private int normalizeLimit(int requested) {
        int configured = Math.max(maxCachedMessages, 1);
        return Math.max(1, Math.min(requested, configured));
    }

    private long normalizeTtlSeconds() {
        return Math.max(ttlSeconds, 60);
    }

    private String dataKey(String sessionId) {
        return keyPrefix + sessionId + ":messages";
    }

    private String markerKey(String sessionId) {
        return keyPrefix + sessionId + ":loaded";
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    private static class CachedContextMessage {
        private String role;
        private String content;
    }
}
