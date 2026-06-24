package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.agent.context.ConversationContextCache;
import com.kama.jchatmind.converter.ChatSessionConverter;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.AgentMapper;
import com.kama.jchatmind.mapper.ChatSessionMapper;
import com.kama.jchatmind.model.dto.ChatSessionDTO;
import com.kama.jchatmind.model.entity.ChatSession;
import com.kama.jchatmind.model.request.CreateChatSessionRequest;
import com.kama.jchatmind.model.request.UpdateChatSessionRequest;
import com.kama.jchatmind.model.response.CreateChatSessionResponse;
import com.kama.jchatmind.model.response.GetChatSessionResponse;
import com.kama.jchatmind.model.response.GetChatSessionsResponse;
import com.kama.jchatmind.model.vo.ChatSessionVO;
import com.kama.jchatmind.service.ChatSessionFacadeService;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@AllArgsConstructor
public class ChatSessionFacadeServiceImpl implements ChatSessionFacadeService {

    private final ChatSessionMapper chatSessionMapper;
    private final ChatSessionConverter chatSessionConverter;
    private final AgentMapper agentMapper;
    private final CurrentUser currentUser;
    private final ConversationContextCache conversationContextCache;

    @Override
    public GetChatSessionsResponse getChatSessions() {
        List<ChatSession> chatSessions = chatSessionMapper.selectAllByUserId(requireCurrentUserId());
        List<ChatSessionVO> result = new ArrayList<>();
        for (ChatSession chatSession : chatSessions) {
            try {
                result.add(chatSessionConverter.toVO(chatSession));
            } catch (JsonProcessingException e) {
                throw new RuntimeException(e);
            }
        }
        return GetChatSessionsResponse.builder()
                .chatSessions(result.toArray(new ChatSessionVO[0]))
                .build();
    }

    @Override
    public GetChatSessionResponse getChatSession(String chatSessionId) {
        ChatSession chatSession = chatSessionMapper.selectByIdAndUserId(chatSessionId, requireCurrentUserId());
        if (chatSession == null) {
            throw new BizException("Chat session does not exist or is not accessible: " + chatSessionId);
        }
        try {
            return GetChatSessionResponse.builder()
                    .chatSession(chatSessionConverter.toVO(chatSession))
                    .build();
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public GetChatSessionsResponse getChatSessionsByAgentId(String agentId) {
        String userId = requireCurrentUserId();
        validateAgentBelongsToCurrentUser(agentId, userId);
        List<ChatSession> chatSessions = chatSessionMapper.selectByAgentIdAndUserId(agentId, userId);
        List<ChatSessionVO> result = new ArrayList<>();
        for (ChatSession chatSession : chatSessions) {
            try {
                result.add(chatSessionConverter.toVO(chatSession));
            } catch (JsonProcessingException e) {
                throw new RuntimeException(e);
            }
        }
        return GetChatSessionsResponse.builder()
                .chatSessions(result.toArray(new ChatSessionVO[0]))
                .build();
    }

    @Override
    public CreateChatSessionResponse createChatSession(CreateChatSessionRequest request) {
        try {
            ChatSessionDTO chatSessionDTO = chatSessionConverter.toDTO(request);
            validateAgentBelongsToCurrentUser(chatSessionDTO.getAgentId(), requireCurrentUserId());

            ChatSession chatSession = chatSessionConverter.toEntity(chatSessionDTO);
            chatSession.setId(UUID.randomUUID().toString());
            LocalDateTime now = LocalDateTime.now();
            chatSession.setCreatedAt(now);
            chatSession.setUpdatedAt(now);

            int result = chatSessionMapper.insert(chatSession);
            if (result <= 0) {
                throw new BizException("Failed to create chat session");
            }
            if (chatSessionMapper.selectById(chatSession.getId()) == null) {
                throw new BizException("Chat session insert was not persisted: " + chatSession.getId());
            }

            return CreateChatSessionResponse.builder()
                    .chatSessionId(chatSession.getId())
                    .build();
        } catch (JsonProcessingException e) {
            throw new BizException("Failed to serialize chat session: " + e.getMessage());
        }
    }

    @Override
    public void deleteChatSession(String chatSessionId) {
        String userId = requireCurrentUserId();
        ChatSession chatSession = chatSessionMapper.selectByIdAndUserId(chatSessionId, userId);
        if (chatSession == null) {
            throw new BizException("Chat session does not exist or is not accessible: " + chatSessionId);
        }

        int result = chatSessionMapper.deleteByIdAndUserId(chatSessionId, userId);
        if (result <= 0) {
            throw new BizException("Failed to delete chat session");
        }
        conversationContextCache.evict(chatSessionId);
    }

    @Override
    public void updateChatSession(String chatSessionId, UpdateChatSessionRequest request) {
        try {
            String userId = requireCurrentUserId();
            ChatSession existingChatSession = chatSessionMapper.selectByIdAndUserId(chatSessionId, userId);
            if (existingChatSession == null) {
                throw new BizException("Chat session does not exist or is not accessible: " + chatSessionId);
            }

            ChatSessionDTO chatSessionDTO = chatSessionConverter.toDTO(existingChatSession);
            chatSessionConverter.updateDTOFromRequest(chatSessionDTO, request);
            ChatSession updatedChatSession = chatSessionConverter.toEntity(chatSessionDTO);

            updatedChatSession.setId(existingChatSession.getId());
            updatedChatSession.setAgentId(existingChatSession.getAgentId());
            updatedChatSession.setCreatedAt(existingChatSession.getCreatedAt());
            updatedChatSession.setUpdatedAt(LocalDateTime.now());

            int result = chatSessionMapper.updateByIdAndUserId(updatedChatSession, userId);
            if (result <= 0) {
                throw new BizException("Failed to update chat session");
            }
        } catch (JsonProcessingException e) {
            throw new BizException("Failed to serialize chat session: " + e.getMessage());
        }
    }

    private void validateAgentBelongsToCurrentUser(String agentId, String userId) {
        if (agentId == null || agentId.isBlank()) {
            throw new BizException("Agent cannot be empty");
        }
        if (agentMapper.selectByIdAndUserId(agentId, userId) == null) {
            throw new BizException("Agent does not exist or is not accessible: " + agentId);
        }
    }

    private String requireCurrentUserId() {
        String userId = currentUser.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new BizException("User is not logged in");
        }
        return userId;
    }
}
