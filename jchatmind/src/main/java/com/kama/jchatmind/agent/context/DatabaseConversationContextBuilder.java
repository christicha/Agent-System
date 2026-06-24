package com.kama.jchatmind.agent.context;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.kama.jchatmind.converter.ChatMessageConverter;
import com.kama.jchatmind.mapper.ChatMessageMapper;
import com.kama.jchatmind.model.dto.ChatMessageDTO;
import com.kama.jchatmind.model.entity.ChatMessage;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

@Component
public class DatabaseConversationContextBuilder implements ConversationContextBuilder {

    private final ChatMessageMapper chatMessageMapper;
    private final ChatMessageConverter chatMessageConverter;

    public DatabaseConversationContextBuilder(
            ChatMessageMapper chatMessageMapper,
            ChatMessageConverter chatMessageConverter
    ) {
        this.chatMessageMapper = chatMessageMapper;
        this.chatMessageConverter = chatMessageConverter;
    }

    @Override
    public List<Message> build(String sessionId, int maxMessages) {
        List<ChatMessage> storedMessages = chatMessageMapper.selectContextBySessionIdRecently(
                sessionId,
                maxMessages
        );
        List<Message> context = new ArrayList<>();
        for (ChatMessage storedMessage : storedMessages) {
            ChatMessageDTO dto = toDTO(storedMessage);
            if (!StringUtils.hasText(dto.getContent())) {
                continue;
            }
            if (dto.getMessageType() == ChatMessageDTO.MessageType.USER_INPUT) {
                context.add(new UserMessage(dto.getContent()));
            } else if (dto.getMessageType() == ChatMessageDTO.MessageType.FINAL_ANSWER) {
                context.add(new AssistantMessage(dto.getContent()));
            }
        }
        return context;
    }

    private ChatMessageDTO toDTO(ChatMessage message) {
        try {
            return chatMessageConverter.toDTO(message);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to restore conversation context", e);
        }
    }
}
