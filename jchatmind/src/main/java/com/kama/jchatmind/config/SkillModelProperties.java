package com.kama.jchatmind.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "skill.models")
public class SkillModelProperties {
    private ChatModelProperties.ModelConfig metadata;
    private ChatModelProperties.ModelConfig router;
}
