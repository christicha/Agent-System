package com.kama.jchatmind.agent.context;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CachedConversationContextBuilderTest {

    @Test
    void returnsRedisContextWithoutQueryingDatabase() {
        DatabaseConversationContextBuilder databaseBuilder =
                mock(DatabaseConversationContextBuilder.class);
        ConversationContextCache cache = mock(ConversationContextCache.class);
        List<Message> cached = List.of(new UserMessage("cached"));
        when(cache.get("session-1", 20)).thenReturn(Optional.of(cached));

        CachedConversationContextBuilder builder =
                new CachedConversationContextBuilder(databaseBuilder, cache);

        assertEquals(cached, builder.build("session-1", 20));
        verify(databaseBuilder, never()).build("session-1", 20);
    }

    @Test
    void fallsBackToDatabaseAndPopulatesRedis() {
        DatabaseConversationContextBuilder databaseBuilder =
                mock(DatabaseConversationContextBuilder.class);
        ConversationContextCache cache = mock(ConversationContextCache.class);
        List<Message> stored = List.of(new UserMessage("stored"));
        when(cache.get("session-1", 20)).thenReturn(Optional.empty());
        when(databaseBuilder.build("session-1", 20)).thenReturn(stored);

        CachedConversationContextBuilder builder =
                new CachedConversationContextBuilder(databaseBuilder, cache);

        assertEquals(stored, builder.build("session-1", 20));
        verify(cache).replace("session-1", stored);
    }
}
