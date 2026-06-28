package com.kama.jchatmind.model.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class AgentVO {
    private String id;

    private String name;

    private String description;

    private String systemPrompt;

    private String model;

    private List<String> allowedTools;

    private List<String> allowedKbs;

    private List<String> allowedSkills;

    private com.kama.jchatmind.model.dto.AgentDTO.ChatOptions chatOptions;
}
