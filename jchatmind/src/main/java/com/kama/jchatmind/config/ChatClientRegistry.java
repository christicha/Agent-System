package com.kama.jchatmind.config;

import com.kama.jchatmind.model.vo.ChatModelVO;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Locale;
import java.util.stream.Collectors;

@Component
public class ChatClientRegistry {

    private final Map<String, ChatModelFactory> factoriesByProvider;
    private volatile Map<String, ChatClient> chatClients;
    private volatile Map<String, ChatModelProperties.ModelConfig> modelConfigs;

    public ChatClientRegistry(
            ChatModelProperties properties,
            List<ChatModelFactory> factories
    ) {
        this.factoriesByProvider = factories.stream()
                .collect(Collectors.toMap(ChatModelFactory::provider, factory -> factory));
        reload(properties.getModels());
    }

    public synchronized void reload(List<ChatModelProperties.ModelConfig> models) {
        Map<String, ChatClient> nextChatClients = new LinkedHashMap<>();
        Map<String, ChatModelProperties.ModelConfig> nextModelConfigs = new LinkedHashMap<>();

        for (ChatModelProperties.ModelConfig config : models) {
            validate(config);
            String provider = normalize(config.getProvider());
            ChatModelFactory factory = factoriesByProvider.get(provider);
            if (factory == null) {
                throw new IllegalStateException("Unsupported chat model provider: " + config.getProvider());
            }
            if (nextChatClients.containsKey(config.getId())) {
                throw new IllegalStateException("Duplicate chat model id: " + config.getId());
            }
            nextChatClients.put(config.getId(), factory.create(config));
            nextModelConfigs.put(config.getId(), config);
        }

        this.chatClients = Collections.unmodifiableMap(nextChatClients);
        this.modelConfigs = Collections.unmodifiableMap(nextModelConfigs);
    }

    public ChatClient get(String key) {
        return chatClients.get(key);
    }

    public boolean contains(String key) {
        return chatClients.containsKey(key);
    }

    public List<ChatModelVO> listModels() {
        return modelConfigs.values().stream()
                .map(config -> ChatModelVO.builder()
                        .id(config.getId())
                        .provider(config.getProvider())
                        .model(config.getModel())
                        .label(StringUtils.hasText(config.getLabel()) ? config.getLabel() : config.getId())
                        .build())
                .toList();
    }

    private void validate(ChatModelProperties.ModelConfig config) {
        if (!StringUtils.hasText(config.getId())) {
            throw new IllegalStateException("Chat model id cannot be empty");
        }
        if (!StringUtils.hasText(config.getProvider())) {
            throw new IllegalStateException("Chat model provider cannot be empty: " + config.getId());
        }
        if (!StringUtils.hasText(config.getModel())) {
            throw new IllegalStateException("Chat model name cannot be empty: " + config.getId());
        }
        if (Objects.equals(normalize(config.getProvider()), "openai") && !StringUtils.hasText(config.getApiKey())) {
            throw new IllegalStateException("OpenAI compatible model apiKey cannot be empty: " + config.getId());
        }
    }

    private String normalize(String provider) {
        return provider == null ? "" : provider.toLowerCase(Locale.ROOT);
    }
}
