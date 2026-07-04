package com.kama.jchatmind.model.entity;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class SkillAsset {
    private String id;
    private String skillId;
    private String userId;
    private String filename;
    private String relativePath;
    private String filePath;
    private String contentType;
    private Long size;
    private String contentPreview;
    private String metadata;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
