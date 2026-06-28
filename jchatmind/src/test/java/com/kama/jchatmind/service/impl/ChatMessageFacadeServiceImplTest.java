package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.agent.context.ConversationContextCache;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.converter.ChatMessageConverter;
import com.kama.jchatmind.mapper.ChatMessageMapper;
import com.kama.jchatmind.mapper.ChatSessionMapper;
import com.kama.jchatmind.model.entity.ChatMessage;
import com.kama.jchatmind.model.entity.ChatSession;
import com.kama.jchatmind.model.response.GetChatMessagesResponse;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatMessageFacadeServiceImplTest {

    @Test
    void returnsLatestPageInDisplayOrderWithNextCursor() {
        ChatMessageMapper messageMapper = mock(ChatMessageMapper.class);
        ChatSessionMapper sessionMapper = mock(ChatSessionMapper.class);
        CurrentUser currentUser = mock(CurrentUser.class);
        when(currentUser.getUserId()).thenReturn("00000000-0000-0000-0000-000000000001");
        when(sessionMapper.selectByIdAndUserId(
                "00000000-0000-0000-0000-000000000002",
                "00000000-0000-0000-0000-000000000001"
        )).thenReturn(ChatSession.builder()
                .id("00000000-0000-0000-0000-000000000002")
                .agentId("00000000-0000-0000-0000-000000000003")
                .build());

        List<ChatMessage> descending = new ArrayList<>();
        LocalDateTime base = LocalDateTime.of(2026, 6, 20, 12, 0);
        for (int index = 20; index >= 0; index--) {
            descending.add(ChatMessage.builder()
                    .id(UUID.nameUUIDFromBytes(("message-" + index).getBytes()).toString())
                    .sessionId("00000000-0000-0000-0000-000000000002")
                    .role(index % 2 == 0 ? "user" : "assistant")
                    .content("message-" + index)
                    .metadata("{}")
                    .turnId(UUID.nameUUIDFromBytes(("turn-" + index).getBytes()).toString())
                    .messageType(index % 2 == 0 ? "USER_INPUT" : "FINAL_ANSWER")
                    .includeInContext(true)
                    .createdAt(base.plusMinutes(index))
                    .updatedAt(base.plusMinutes(index))
                    .build());
        }
        when(messageMapper.selectPageBySessionIdAndUserId(
                eq("00000000-0000-0000-0000-000000000002"),
                eq("00000000-0000-0000-0000-000000000001"),
                isNull(),
                isNull(),
                eq(21)
        )).thenReturn(descending);

        ChatMessageFacadeServiceImpl service = new ChatMessageFacadeServiceImpl(
                messageMapper,
                sessionMapper,
                new ChatMessageConverter(new ObjectMapper()),
                mock(ApplicationEventPublisher.class),
                currentUser,
                mock(ConversationContextCache.class)
        );

        GetChatMessagesResponse response = service.getChatMessagesBySessionId(
                "00000000-0000-0000-0000-000000000002",
                null,
                20
        );

        assertEquals(20, response.getChatMessages().length);
        assertEquals("message-1", response.getChatMessages()[0].getContent());
        assertEquals("message-20", response.getChatMessages()[19].getContent());
        assertTrue(response.isHasMore());
        assertNotNull(response.getNextCursor());
    }
}
