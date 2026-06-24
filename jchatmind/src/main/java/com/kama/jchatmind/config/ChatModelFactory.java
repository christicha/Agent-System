package com.kama.jchatmind.config;

import org.springframework.ai.chat.client.ChatClient;

public interface ChatModelFactory {
    String provider();

    ChatClient create(ChatModelProperties.ModelConfig config);
}
