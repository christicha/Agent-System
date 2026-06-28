package com.kama.jchatmind.model.entity;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class Skill {
    private String id;
    private String userId;
    private String kbId;
    private String name;
    private String description;
    private String rootPath;
    private String skillMdPath;
    private String metadata;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
