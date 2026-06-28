package com.kama.jchatmind.agent.context;

import org.springframework.ai.chat.messages.Message;

import java.util.List;
import java.util.Optional;

public interface ConversationContextCache {

    Optional<List<Message>> get(String sessionId, int maxMessages);

    void replace(String sessionId, List<Message> messages);

    void appendCompletedTurn(String sessionId, String userInput, String finalAnswer);

    void evict(String sessionId);
}
