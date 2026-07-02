package com.kama.jchatmind.service.impl;

import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.ChatSessionMapper;
import com.kama.jchatmind.service.AgentRunControlService;
import com.kama.jchatmind.service.ChatRunControlFacadeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ChatRunControlFacadeServiceImpl implements ChatRunControlFacadeService {

    private final ChatSessionMapper chatSessionMapper;
    private final CurrentUser currentUser;
    private final AgentRunControlService agentRunControlService;

    @Override
    public void cancel(String chatSessionId) {
        String userId = currentUser.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new BizException("User is not logged in");
        }
        if (chatSessionMapper.selectByIdAndUserId(chatSessionId, userId) == null) {
            throw new BizException("Session does not exist or is not accessible: " + chatSessionId);
        }
        agentRunControlService.requestCancel(chatSessionId);
    }
}
