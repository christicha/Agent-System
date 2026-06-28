package com.kama.jchatmind.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.config.SkillChatClientProvider;
import com.kama.jchatmind.model.dto.SkillMetadata;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
@Slf4j
public class SkillMetadataService {
    private final SkillChatClientProvider skillChatClientProvider;
    private final ObjectMapper objectMapper;

    public SkillMetadata extract(String filename, String readmeContent) {
        SkillMetadata fallback = fallback(filename, readmeContent);
        ChatClient chatClient = skillChatClientProvider.metadataClient();
        if (chatClient == null) {
            log.warn("Skill metadata model is unavailable, fallback to local parser");
            return fallback;
        }
        try {
            String response = chatClient.prompt()
                    .system("""
                            You extract structured metadata for an agent skill.
                            Return only compact JSON with these string fields:
                            name, description, whenToUse, howToUse, constraints, outputFormat.
                            description must be a stable short skill description in Chinese.
                            Do not wrap JSON in markdown fences.
                            """)
                    .user("""
                            File name: %s

                            README/SKILL content:
                            %s
                            """.formatted(filename, limit(readmeContent, 12000)))
                    .call()
                    .content();
            SkillMetadata extracted = parseJson(response);
            return mergeFallback(extracted, fallback);
        } catch (Exception e) {
            log.warn("Failed to extract skill metadata, fallback to local parser", e);
            return fallback;
        }
    }

    private SkillMetadata parseJson(String text) throws Exception {
        JsonNode root = objectMapper.readTree(stripMarkdownFence(text));
        return SkillMetadata.builder()
                .name(root.path("name").asText(""))
                .description(root.path("description").asText(""))
                .whenToUse(root.path("whenToUse").asText(""))
                .howToUse(root.path("howToUse").asText(""))
                .constraints(root.path("constraints").asText(""))
                .outputFormat(root.path("outputFormat").asText(""))
                .build();
    }

    private SkillMetadata mergeFallback(SkillMetadata metadata, SkillMetadata fallback) {
        return SkillMetadata.builder()
                .name(or(metadata.getName(), fallback.getName()))
                .description(or(metadata.getDescription(), fallback.getDescription()))
                .whenToUse(or(metadata.getWhenToUse(), fallback.getWhenToUse()))
                .howToUse(or(metadata.getHowToUse(), fallback.getHowToUse()))
                .constraints(or(metadata.getConstraints(), fallback.getConstraints()))
                .outputFormat(or(metadata.getOutputFormat(), fallback.getOutputFormat()))
                .build();
    }

    private SkillMetadata fallback(String filename, String content) {
        String name = inferName(filename, content);
        String description = inferDescription(content);
        return SkillMetadata.builder()
                .name(name)
                .description(description)
                .whenToUse(description)
                .howToUse("根据用户问题判断是否需要该 Skill；需要时优先检索 Skill 知识源，再结合用户知识库回答。")
                .constraints("不要编造 Skill 文档和用户知识库中不存在的事实。")
                .outputFormat("使用自然语言直接回答用户问题。")
                .build();
    }

    private String inferName(String filename, String content) {
        for (String line : content.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                String name = trimmed.replaceFirst("^#+", "").trim();
                if (StringUtils.hasText(name)) {
                    return name;
                }
            }
        }
        return filename == null ? "User imported skill" : filename.replaceFirst("(?i)\\.(zip|md|markdown)$", "");
    }

    private String inferDescription(String content) {
        for (String line : content.split("\\R")) {
            String trimmed = line.trim();
            if (StringUtils.hasText(trimmed) && !trimmed.startsWith("#")) {
                return trimmed.length() > 300 ? trimmed.substring(0, 300) : trimmed;
            }
        }
        return "User imported skill";
    }

    private String stripMarkdownFence(String text) {
        if (text == null) {
            return "{}";
        }
        String trimmed = text.trim();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("^```[a-zA-Z]*\\s*", "");
            trimmed = trimmed.replaceFirst("\\s*```$", "");
        }
        return trimmed;
    }

    private String limit(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength);
    }

    private String or(String value, String fallback) {
        return StringUtils.hasText(value) ? value : fallback;
    }
}
