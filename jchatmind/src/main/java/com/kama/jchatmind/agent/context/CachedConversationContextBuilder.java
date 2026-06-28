package com.kama.jchatmind.agent.context;

import org.springframework.ai.chat.messages.Message;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@Primary
public class CachedConversationContextBuilder implements ConversationContextBuilder {

    private final DatabaseConversationContextBuilder databaseBuilder;
    private final ConversationContextCache contextCache;

    public CachedConversationContextBuilder(
            DatabaseConversationContextBuilder databaseBuilder,
            ConversationContextCache contextCache
    ) {
        this.databaseBuilder = databaseBuilder;
        this.contextCache = contextCache;
    }

    @Override
    public List<Message> build(String sessionId, int maxMessages) {
        return contextCache.get(sessionId, maxMessages)
                .orElseGet(() -> {
                    List<Message> messages = databaseBuilder.build(sessionId, maxMessages);
                    contextCache.replace(sessionId, messages);
                    return messages;
                });
    }
}
