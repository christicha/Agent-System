package com.kama.jchatmind.model.entity;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class SkillScript {
    private String id;
    private String skillId;
    private String userId;
    private String toolName;
    private String name;
    private String description;
    private String scriptPath;
    private String runtime;
    private String metadata;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
