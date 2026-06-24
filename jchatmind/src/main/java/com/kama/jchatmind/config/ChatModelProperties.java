package com.kama.jchatmind.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Data
@Component
@ConfigurationProperties(prefix = "chat-models")
public class ChatModelProperties {
    private List<ModelConfig> models = new ArrayList<>();

    @Data
    public static class ModelConfig {
        private String id;
        private String provider;
        private String model;
        private String label;
        private String baseUrl;
        private String apiKey;
        private Double temperature;
        private Double topP;
        private String proxyHost;
        private Integer proxyPort;
        private Integer connectTimeoutSeconds;
        private Integer readTimeoutSeconds;
    }
}
