package com.kama.jchatmind.model.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class SkillVO {
    private String id;
    private String name;
    private String description;
    private String knowledgeBaseId;
    private String whenToUse;
    private String howToUse;
    private String constraints;
    private String outputFormat;
    private String uploadStatus;
    private String status;
    private Integer totalDocuments;
    private Integer completedDocuments;
    private Integer failedDocuments;
    private Integer indexingDocuments;
    private Integer indexProgress;
    private Integer scriptCount;
    private Integer assetCount;
}
