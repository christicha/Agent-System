package com.kama.jchatmind.agent;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ToolMessageSequenceSanitizer {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private ToolMessageSequenceSanitizer() {
    }

    public static List<Message> sanitize(List<Message> messages) {
        return sanitize(messages, false);
    }

    public static List<Message> sanitizePersisted(List<Message> messages) {
        return sanitize(messages, true);
    }

    private static List<Message> sanitize(List<Message> messages, boolean dropFailedToolGroups) {
        List<Message> sanitized = new ArrayList<>();
        int index = 0;

        while (index < messages.size()) {
            Message message = messages.get(index);

            if (message instanceof ToolResponseMessage) {
                index++;
                continue;
            }

            if (!(message instanceof AssistantMessage assistantMessage)
                    || assistantMessage.getToolCalls() == null
                    || assistantMessage.getToolCalls().isEmpty()) {
                sanitized.add(message);
                index++;
                continue;
            }

            List<AssistantMessage.ToolCall> toolCalls = assistantMessage.getToolCalls();
            Set<String> requiredIds = new HashSet<>();
            for (AssistantMessage.ToolCall toolCall : toolCalls) {
                if (toolCall.id() != null && !toolCall.id().isBlank()) {
                    requiredIds.add(toolCall.id());
                }
            }

            List<Message> responseMessages = new ArrayList<>();
            Set<String> responseIds = new HashSet<>();
            int responseIndex = index + 1;
            int responseCount = 0;
            while (responseIndex < messages.size()
                    && messages.get(responseIndex) instanceof ToolResponseMessage toolResponseMessage) {
                responseMessages.add(toolResponseMessage);
                for (ToolResponseMessage.ToolResponse response : toolResponseMessage.getResponses()) {
                    responseCount++;
                    if (response.id() != null && !response.id().isBlank()) {
                        responseIds.add(response.id());
                    }
                }
                responseIndex++;
            }

            boolean completeById = !requiredIds.isEmpty() && responseIds.containsAll(requiredIds);
            boolean completeByCount = requiredIds.isEmpty() && responseCount >= toolCalls.size();
            boolean failedToolGroup = dropFailedToolGroups && containsFailedToolResult(responseMessages);
            if ((completeById || completeByCount) && !failedToolGroup) {
                sanitized.add(assistantMessage);
                sanitized.addAll(responseMessages);
            }

            index = responseIndex;
        }

        return sanitized;
    }

    private static boolean containsFailedToolResult(List<Message> responseMessages) {
        for (Message message : responseMessages) {
            ToolResponseMessage toolResponseMessage = (ToolResponseMessage) message;
            for (ToolResponseMessage.ToolResponse response : toolResponseMessage.getResponses()) {
                try {
                    JsonNode root = OBJECT_MAPPER.readTree(response.responseData());
                    if (root.has("success") && !root.path("success").asBoolean()) {
                        return true;
                    }
                } catch (Exception ignored) {
                    // Non-ToolResult responses are retained.
                }
            }
        }
        return false;
    }
}
