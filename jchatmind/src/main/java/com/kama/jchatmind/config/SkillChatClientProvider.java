package com.kama.jchatmind.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@Component
@Slf4j
public class SkillChatClientProvider {
    private final SkillModelProperties properties;
    private final Map<String, ChatModelFactory> factoriesByProvider;

    public SkillChatClientProvider(
            SkillModelProperties properties,
            List<ChatModelFactory> factories
    ) {
        this.properties = properties;
        this.factoriesByProvider = factories.stream()
                .collect(Collectors.toMap(ChatModelFactory::provider, factory -> factory));
    }

    public ChatClient metadataClient() {
        return create("metadata", properties.getMetadata());
    }

    public ChatClient routerClient() {
        return create("router", properties.getRouter());
    }

    private ChatClient create(String purpose, ChatModelProperties.ModelConfig config) {
        if (config == null) {
            log.warn("Skill {} model is not configured", purpose);
            return null;
        }
        if (!StringUtils.hasText(config.getProvider()) || !StringUtils.hasText(config.getModel())) {
            log.warn("Skill {} model config is incomplete: provider/model cannot be empty", purpose);
            return null;
        }
        String provider = config.getProvider().toLowerCase(Locale.ROOT);
        ChatModelFactory factory = factoriesByProvider.get(provider);
        if (factory == null) {
            log.warn("Skill {} model provider is unsupported: {}", purpose, config.getProvider());
            return null;
        }
        if ("openai".equals(provider) && !StringUtils.hasText(config.getApiKey())) {
            log.warn("Skill {} OpenAI-compatible model api-key cannot be empty", purpose);
            return null;
        }
        return factory.create(config);
    }
}
