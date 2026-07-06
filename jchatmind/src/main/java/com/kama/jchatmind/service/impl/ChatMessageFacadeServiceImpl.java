package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.kama.jchatmind.agent.context.ConversationContextCache;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.converter.ChatMessageConverter;
import com.kama.jchatmind.event.ChatEvent;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.ChatMessageMapper;
import com.kama.jchatmind.mapper.ChatSessionMapper;
import com.kama.jchatmind.model.dto.ChatMessageDTO;
import com.kama.jchatmind.model.entity.ChatMessage;
import com.kama.jchatmind.model.entity.ChatSession;
import com.kama.jchatmind.model.request.CreateChatMessageRequest;
import com.kama.jchatmind.model.request.UpdateChatMessageRequest;
import com.kama.jchatmind.model.response.CreateChatMessageResponse;
import com.kama.jchatmind.model.response.GetChatMessagesResponse;
import com.kama.jchatmind.model.vo.ChatMessageVO;
import com.kama.jchatmind.service.AgentRunControlService;
import com.kama.jchatmind.service.ChatMessageFacadeService;
import lombok.AllArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Service
@AllArgsConstructor
public class ChatMessageFacadeServiceImpl implements ChatMessageFacadeService {

    private final ChatMessageMapper chatMessageMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessageConverter chatMessageConverter;
    private final ApplicationEventPublisher publisher;
    private final CurrentUser currentUser;
    private final ConversationContextCache conversationContextCache;
    private final AgentRunControlService agentRunControlService;

    @Override
    public GetChatMessagesResponse getChatMessagesBySessionId(
            String sessionId,
            String before,
            int requestedLimit
    ) {
        String userId = requireCurrentUserId();
        validateSessionBelongsToCurrentUser(sessionId, userId);
        int limit = Math.max(1, Math.min(requestedLimit, 100));
        MessageCursor cursor = decodeCursor(before);
        List<ChatMessage> chatMessages = chatMessageMapper.selectPageBySessionIdAndUserId(
                sessionId,
                userId,
                cursor == null ? null : cursor.createdAt(),
                cursor == null ? null : cursor.id(),
                limit + 1
        );
        boolean hasMore = chatMessages.size() > limit;
        if (hasMore) {
            chatMessages = new ArrayList<>(chatMessages.subList(0, limit));
        }
        String nextCursor = chatMessages.isEmpty()
                ? null
                : encodeCursor(chatMessages.get(chatMessages.size() - 1));
        Collections.reverse(chatMessages);
        List<ChatMessageVO> result = new ArrayList<>();

        for (ChatMessage chatMessage : chatMessages) {
            try {
                ChatMessageVO vo = chatMessageConverter.toVO(chatMessage);
                result.add(vo);
            } catch (JsonProcessingException e) {
                throw new RuntimeException(e);
            }
        }

        return GetChatMessagesResponse.builder()
                .chatMessages(result.toArray(new ChatMessageVO[0]))
                .nextCursor(nextCursor)
                .hasMore(hasMore)
                .build();
    }

    @Override
    public List<ChatMessageDTO> getChatMessagesBySessionIdRecently(String sessionId, int limit) {
        List<ChatMessage> chatMessages = chatMessageMapper.selectBySessionIdRecently(sessionId, limit);
        List<ChatMessageDTO> result = new ArrayList<>();
        for (ChatMessage chatMessage : chatMessages) {
            try {
                ChatMessageDTO dto = chatMessageConverter.toDTO(chatMessage);
                result.add(dto);
            } catch (JsonProcessingException e) {
                throw new RuntimeException(e);
            }
        }
        return result;
    }

    @Override
    public CreateChatMessageResponse createChatMessage(CreateChatMessageRequest request) {
        String userId = requireCurrentUserId();
        ChatSession chatSession = validateSessionBelongsToCurrentUser(request.getSessionId(), userId);
        if (request.getAgentId() != null && !request.getAgentId().equals(chatSession.getAgentId())) {
            throw new BizException("Agent does not match session or is not accessible: " + request.getAgentId());
        }
        String turnId = UUID.randomUUID().toString();
        if (!agentRunControlService.tryStartTurn(request.getSessionId(), turnId)) {
            throw new BizException("Current session is still running. Please wait for completion or cancel the current answer.");
        }
        ChatMessageDTO userMessage = chatMessageConverter.toDTO(request);
        userMessage.setTurnId(turnId);
        userMessage.setMessageType(ChatMessageDTO.MessageType.USER_INPUT);
        userMessage.setIncludeInContext(true);
        agentRunControlService.clearCancel(request.getSessionId());
        try {
        ChatMessage chatMessage = doCreateChatMessage(userMessage);
        // 发布聊天通知事件
        publisher.publishEvent(new ChatEvent(
                        chatSession.getAgentId(),
                        chatMessage.getSessionId(),
                        chatMessage.getContent(),
                        turnId
                )
        );
        // 返回生成的 chatMessageId
        return CreateChatMessageResponse.builder()
                .chatMessageId(chatMessage.getId())
                .build();
        } catch (RuntimeException e) {
            agentRunControlService.finishTurn(request.getSessionId(), turnId);
            throw e;
        }
    }

    @Override
    public CreateChatMessageResponse createChatMessage(ChatMessageDTO chatMessageDTO) {
        ChatMessage chatMessage = doCreateChatMessage(chatMessageDTO);
        return CreateChatMessageResponse.builder()
                .chatMessageId(chatMessage.getId())
                .build();
    }

    @Override
    public CreateChatMessageResponse agentCreateChatMessage(CreateChatMessageRequest request) {
        ChatMessage chatMessage = doCreateChatMessage(request);
        // 和 createChatMessage 的区别在于，Agent 创建的 chatMessage 不需要发布事件
        return CreateChatMessageResponse.builder()
                .chatMessageId(chatMessage.getId())
                .build();
    }

    private ChatMessage doCreateChatMessage(CreateChatMessageRequest request) {
        // 将 CreateChatMessageRequest 转换为 ChatMessageDTO
        ChatMessageDTO chatMessageDTO = chatMessageConverter.toDTO(request);
        // 将 ChatMessageDTO 转换为 ChatMessage 实体
        return doCreateChatMessage(chatMessageDTO);
    }

    private ChatMessage doCreateChatMessage(ChatMessageDTO chatMessageDTO) {
        try {
            normalizeContextMetadata(chatMessageDTO);
            // 将 ChatMessageDTO 转换为 ChatMessage 实体
            ChatMessage chatMessage = chatMessageConverter.toEntity(chatMessageDTO);
            chatMessage.setId(UUID.randomUUID().toString());

            // 设置创建时间和更新时间
            LocalDateTime now = LocalDateTime.now();
            chatMessage.setCreatedAt(now);
            chatMessage.setUpdatedAt(now);
            // 插入数据库，ID 由数据库自动生成
            int result = chatMessageMapper.insert(chatMessage);
            if (result <= 0) {
                throw new BizException("创建聊天消息失败");
            }
            if (chatMessageMapper.selectById(chatMessage.getId()) == null) {
                throw new BizException("Chat message insert was not persisted: " + chatMessage.getId());
            }
            appendCompletedTurnToCache(chatMessage);
            return chatMessage;
        } catch (JsonProcessingException e) {
            throw new BizException("创建聊天消息时发生序列化错误: " + e.getMessage());
        }
    }

    private void appendCompletedTurnToCache(ChatMessage finalMessage) {
        if (!ChatMessageDTO.MessageType.FINAL_ANSWER.getValue().equals(finalMessage.getMessageType())
                || !Boolean.TRUE.equals(finalMessage.getIncludeInContext())) {
            return;
        }
        ChatMessage userMessage = chatMessageMapper.selectByTurnIdAndMessageType(
                finalMessage.getSessionId(),
                finalMessage.getTurnId(),
                ChatMessageDTO.MessageType.USER_INPUT.getValue()
        );
        if (userMessage != null) {
            conversationContextCache.appendCompletedTurn(
                    finalMessage.getSessionId(),
                    userMessage.getContent(),
                    finalMessage.getContent()
            );
        }
    }

    private void normalizeContextMetadata(ChatMessageDTO message) {
        if (message.getTurnId() == null || message.getTurnId().isBlank()) {
            message.setTurnId(UUID.randomUUID().toString());
        }
        if (message.getMessageType() == null) {
            boolean hasToolCalls = message.getMetadata() != null
                    && message.getMetadata().getToolCalls() != null
                    && !message.getMetadata().getToolCalls().isEmpty();
            ChatMessageDTO.MessageType inferredType = switch (message.getRole()) {
                case USER -> ChatMessageDTO.MessageType.USER_INPUT;
                case TOOL -> ChatMessageDTO.MessageType.TOOL_RESULT;
                case SYSTEM -> ChatMessageDTO.MessageType.SYSTEM_MESSAGE;
                case ASSISTANT -> hasToolCalls
                        ? ChatMessageDTO.MessageType.TOOL_CALL
                        : ChatMessageDTO.MessageType.FINAL_ANSWER;
            };
            message.setMessageType(inferredType);
        }
        if (message.getIncludeInContext() == null) {
            message.setIncludeInContext(
                    message.getMessageType() == ChatMessageDTO.MessageType.USER_INPUT
                            || message.getMessageType() == ChatMessageDTO.MessageType.FINAL_ANSWER
            );
        }
    }

    @Override
    public CreateChatMessageResponse appendChatMessage(String chatMessageId, String appendContent) {
        // 查询现有的聊天消息
        String userId = requireCurrentUserId();
        ChatMessage existingChatMessage = chatMessageMapper.selectByIdAndUserId(chatMessageId, userId);
        if (existingChatMessage == null) {
            throw new BizException("聊天消息不存在: " + chatMessageId);
        }

        // 将追加内容添加到现有内容后面
        String currentContent = existingChatMessage.getContent() != null
                ? existingChatMessage.getContent()
                : "";
        String updatedContent = currentContent + appendContent;

        // 创建更新后的消息对象
        ChatMessage updatedChatMessage = ChatMessage.builder()
                .id(existingChatMessage.getId())
                .sessionId(existingChatMessage.getSessionId())
                .role(existingChatMessage.getRole())
                .content(updatedContent)
                .metadata(existingChatMessage.getMetadata())
                .turnId(existingChatMessage.getTurnId())
                .messageType(existingChatMessage.getMessageType())
                .includeInContext(existingChatMessage.getIncludeInContext())
                .createdAt(existingChatMessage.getCreatedAt())
                .updatedAt(LocalDateTime.now())
                .build();

        // 更新数据库
        int result = chatMessageMapper.updateByIdAndUserId(updatedChatMessage, userId);
        if (result <= 0) {
            throw new BizException("追加聊天消息内容失败");
        }
        conversationContextCache.evict(existingChatMessage.getSessionId());

        // 返回聊天消息ID
        return CreateChatMessageResponse.builder()
                .chatMessageId(chatMessageId)
                .build();
    }

    @Override
    public void deleteChatMessage(String chatMessageId) {
        String userId = requireCurrentUserId();
        ChatMessage chatMessage = chatMessageMapper.selectByIdAndUserId(chatMessageId, userId);
        if (chatMessage == null) {
            throw new BizException("聊天消息不存在: " + chatMessageId);
        }

        int result = chatMessageMapper.deleteByIdAndUserId(chatMessageId, userId);
        if (result <= 0) {
            throw new BizException("删除聊天消息失败");
        }
        conversationContextCache.evict(chatMessage.getSessionId());
    }

    @Override
    public void updateChatMessage(String chatMessageId, UpdateChatMessageRequest request) {
        try {
            // 查询现有的聊天消息
            String userId = requireCurrentUserId();
            ChatMessage existingChatMessage = chatMessageMapper.selectByIdAndUserId(chatMessageId, userId);
            if (existingChatMessage == null) {
                throw new BizException("聊天消息不存在: " + chatMessageId);
            }

            // 将现有 ChatMessage 转换为 ChatMessageDTO
            ChatMessageDTO chatMessageDTO = chatMessageConverter.toDTO(existingChatMessage);

            // 使用 UpdateChatMessageRequest 更新 ChatMessageDTO
            chatMessageConverter.updateDTOFromRequest(chatMessageDTO, request);

            // 将更新后的 ChatMessageDTO 转换回 ChatMessage 实体
            ChatMessage updatedChatMessage = chatMessageConverter.toEntity(chatMessageDTO);

            // 保留原有的 ID、sessionId、role 和创建时间
            updatedChatMessage.setId(existingChatMessage.getId());
            updatedChatMessage.setSessionId(existingChatMessage.getSessionId());
            updatedChatMessage.setRole(existingChatMessage.getRole());
            updatedChatMessage.setCreatedAt(existingChatMessage.getCreatedAt());
            updatedChatMessage.setUpdatedAt(LocalDateTime.now());

            // 更新数据库
            int result = chatMessageMapper.updateByIdAndUserId(updatedChatMessage, userId);
            if (result <= 0) {
                throw new BizException("更新聊天消息失败");
            }
            conversationContextCache.evict(existingChatMessage.getSessionId());
        } catch (JsonProcessingException e) {
            throw new BizException("更新聊天消息时发生序列化错误: " + e.getMessage());
        }
    }

    private ChatSession validateSessionBelongsToCurrentUser(String sessionId, String userId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new BizException("Session cannot be empty");
        }
        ChatSession chatSession = chatSessionMapper.selectByIdAndUserId(sessionId, userId);
        if (chatSession == null) {
            throw new BizException("Session does not exist or is not accessible: " + sessionId);
        }
        return chatSession;
    }

    private String requireCurrentUserId() {
        String userId = currentUser.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new BizException("User is not logged in");
        }
        return userId;
    }

    private String encodeCursor(ChatMessage message) {
        String raw = message.getCreatedAt() + "|" + message.getId();
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private MessageCursor decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String raw = new String(
                    Base64.getUrlDecoder().decode(cursor),
                    StandardCharsets.UTF_8
            );
            int separator = raw.lastIndexOf('|');
            if (separator <= 0 || separator >= raw.length() - 1) {
                throw new IllegalArgumentException("Invalid cursor");
            }
            return new MessageCursor(
                    LocalDateTime.parse(raw.substring(0, separator)),
                    raw.substring(separator + 1)
            );
        } catch (Exception e) {
            throw new BizException("Invalid message cursor");
        }
    }

    private record MessageCursor(LocalDateTime createdAt, String id) {
    }
}

