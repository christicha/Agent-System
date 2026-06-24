package com.kama.jchatmind.agent.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.converter.ChatMessageConverter;
import com.kama.jchatmind.mapper.ChatMessageMapper;
import com.kama.jchatmind.model.entity.ChatMessage;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DatabaseConversationContextBuilderTest {

    @Test
    void includesOnlyUserInputAndFinalAnswer() {
        ChatMessageMapper mapper = mock(ChatMessageMapper.class);
        DatabaseConversationContextBuilder builder = new DatabaseConversationContextBuilder(
                mapper,
                new ChatMessageConverter(new ObjectMapper())
        );
        when(mapper.selectContextBySessionIdRecently("session-1", 20))
                .thenReturn(List.of(
                        message("user", "USER_INPUT", "query weather"),
                        message("assistant", "FINAL_ANSWER", "weather result")
                ));

        List<Message> context = builder.build("session-1", 20);

        assertEquals(2, context.size());
        assertInstanceOf(UserMessage.class, context.get(0));
        assertInstanceOf(AssistantMessage.class, context.get(1));
        assertEquals("query weather", context.get(0).getText());
        assertEquals("weather result", context.get(1).getText());
        verify(mapper).selectContextBySessionIdRecently("session-1", 20);
    }

    private ChatMessage message(String role, String messageType, String content) {
        return ChatMessage.builder()
                .id("message-id")
                .sessionId("session-1")
                .role(role)
                .content(content)
                .metadata("{}")
                .turnId("turn-id")
                .messageType(messageType)
                .includeInContext(true)
                .build();
    }
}
