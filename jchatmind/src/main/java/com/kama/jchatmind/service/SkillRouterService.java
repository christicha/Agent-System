package com.kama.jchatmind.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.config.SkillChatClientProvider;
import com.kama.jchatmind.model.dto.SkillMetadata;
import com.kama.jchatmind.model.entity.Skill;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class SkillRouterService {
    private final SkillChatClientProvider skillChatClientProvider;
    private final ObjectMapper objectMapper;

    public List<Skill> route(String userInput, List<Skill> allowedSkills) {
        if (!StringUtils.hasText(userInput) || allowedSkills == null || allowedSkills.isEmpty()) {
            return List.of();
        }
        ChatClient chatClient = skillChatClientProvider.routerClient();
        if (chatClient == null) {
            log.warn("Skill router model is unavailable, no skill will be auto-activated");
            return List.of();
        }
        try {
            String response = chatClient.prompt()
                    .system("""
                            You are a skill router. Decide which skills should be activated for the current user request.
                            Return only JSON: {"skillIds":["id1"],"reason":"short reason"}.
                            Return an empty skillIds array when no skill is needed.
                            Select only from the provided skill ids.
                            """)
                    .user("""
                            User request:
                            %s

                            Available skills:
                            %s
                            """.formatted(userInput, formatAllowedSkills(allowedSkills)))
                    .call()
                    .content();
            Set<String> selectedIds = parseSelectedIds(response);
            if (selectedIds.isEmpty()) {
                return List.of();
            }
            return allowedSkills.stream()
                    .filter(skill -> selectedIds.contains(skill.getId()))
                    .toList();
        } catch (Exception e) {
            log.warn("Skill router failed, no skill will be auto-activated", e);
            return List.of();
        }
    }

    private String formatAllowedSkills(List<Skill> skills) {
        List<String> lines = new ArrayList<>();
        for (Skill skill : skills) {
            SkillMetadata metadata = parseMetadata(skill);
            lines.add("""
                    - id: %s
                      name: %s
                      description: %s
                      whenToUse: %s
                    """.formatted(
                    skill.getId(),
                    skill.getName(),
                    skill.getDescription(),
                    metadata.getWhenToUse()
            ));
        }
        return String.join("\n", lines);
    }

    private Set<String> parseSelectedIds(String response) throws Exception {
        JsonNode root = objectMapper.readTree(stripMarkdownFence(response));
        JsonNode skillIds = root.path("skillIds");
        Set<String> result = new HashSet<>();
        if (skillIds.isArray()) {
            for (JsonNode skillId : skillIds) {
                if (StringUtils.hasText(skillId.asText())) {
                    result.add(skillId.asText());
                }
            }
        }
        return result;
    }

    private SkillMetadata parseMetadata(Skill skill) {
        try {
            if (StringUtils.hasText(skill.getMetadata())) {
                return objectMapper.readValue(skill.getMetadata(), SkillMetadata.class);
            }
        } catch (Exception e) {
            log.debug("Failed to parse skill metadata for routing: skillId={}", skill.getId(), e);
        }
        return SkillMetadata.builder()
                .description(skill.getDescription())
                .whenToUse(skill.getDescription())
                .build();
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
}
