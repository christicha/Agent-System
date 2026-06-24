package com.kama.jchatmind.agent.context;

import org.springframework.ai.chat.messages.Message;

import java.util.List;

public interface ConversationContextBuilder {

    List<Message> build(String sessionId, int maxMessages);
}
