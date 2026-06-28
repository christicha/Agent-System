package com.kama.jchatmind.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SkillMetadata {
    private String name;
    private String description;
    private String whenToUse;
    private String howToUse;
    private String constraints;
    private String outputFormat;
}
