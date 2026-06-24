package com.kama.jchatmind.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class OllamaChatModelFactory implements ChatModelFactory {

    @Override
    public String provider() {
        return "ollama";
    }

    @Override
    public ChatClient create(ChatModelProperties.ModelConfig config) {
        OllamaChatOptions.Builder optionsBuilder = OllamaChatOptions.builder()
                .model(config.getModel());
        if (config.getTemperature() != null) {
            optionsBuilder.temperature(config.getTemperature());
        }
        if (config.getTopP() != null) {
            optionsBuilder.topP(config.getTopP());
        }

        OllamaApi.Builder apiBuilder = OllamaApi.builder();
        if (StringUtils.hasText(config.getBaseUrl())) {
            apiBuilder.baseUrl(config.getBaseUrl());
        }

        OllamaChatModel chatModel = OllamaChatModel.builder()
                .ollamaApi(apiBuilder.build())
                .defaultOptions(optionsBuilder.build())
                .build();
        return ChatClient.create(chatModel);
    }
}
