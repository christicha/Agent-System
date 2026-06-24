package com.kama.jchatmind.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.retry.RetryUtils;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import io.micrometer.observation.ObservationRegistry;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.time.Duration;

@Component
public class OpenAiChatModelFactory implements ChatModelFactory {

    @Override
    public String provider() {
        return "openai";
    }

    @Override
    public ChatClient create(ChatModelProperties.ModelConfig config) {
        OpenAiApi.Builder apiBuilder = OpenAiApi.builder()
                .apiKey(config.getApiKey());
        if (StringUtils.hasText(config.getBaseUrl())) {
            apiBuilder.baseUrl(config.getBaseUrl());
        }
        SimpleClientHttpRequestFactory requestFactory = buildRequestFactory(config);
        if (requestFactory != null) {
            apiBuilder.restClientBuilder(org.springframework.web.client.RestClient.builder()
                    .requestFactory(requestFactory));
        }

        OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder()
                .model(config.getModel());
        if (config.getTemperature() != null) {
            optionsBuilder.temperature(config.getTemperature());
        }
        if (config.getTopP() != null) {
            optionsBuilder.topP(config.getTopP());
        }

        OpenAiChatModel chatModel = new OpenAiChatModel(
                apiBuilder.build(),
                optionsBuilder.build(),
                ToolCallingManager.builder().build(),
                RetryUtils.DEFAULT_RETRY_TEMPLATE,
                ObservationRegistry.NOOP
        );
        return ChatClient.create(chatModel);
    }

    private SimpleClientHttpRequestFactory buildRequestFactory(ChatModelProperties.ModelConfig config) {
        boolean hasProxy = StringUtils.hasText(config.getProxyHost()) && config.getProxyPort() != null;
        boolean hasTimeout = config.getConnectTimeoutSeconds() != null || config.getReadTimeoutSeconds() != null;
        if (!hasProxy && !hasTimeout) {
            return null;
        }

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        if (hasProxy) {
            requestFactory.setProxy(new Proxy(
                    Proxy.Type.HTTP,
                    new InetSocketAddress(config.getProxyHost(), config.getProxyPort())
            ));
        }
        if (config.getConnectTimeoutSeconds() != null) {
            requestFactory.setConnectTimeout(Duration.ofSeconds(config.getConnectTimeoutSeconds()));
        }
        if (config.getReadTimeoutSeconds() != null) {
            requestFactory.setReadTimeout(Duration.ofSeconds(config.getReadTimeoutSeconds()));
        }
        return requestFactory;
    }
}
