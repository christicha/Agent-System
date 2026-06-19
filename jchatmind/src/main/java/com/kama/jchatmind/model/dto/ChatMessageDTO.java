package com.kama.jchatmind.model.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
public class ChatMessageDTO {
    private String id;

    private String sessionId;

    private RoleType role;

    private String content;

    private MetaData metadata;

    private String turnId;

    private MessageType messageType;

    private Boolean includeInContext;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MetaData {
        private ToolResponseMessage.ToolResponse toolResponse;
        private List<AssistantMessage.ToolCall> toolCalls;
    }

    @Getter
    @AllArgsConstructor
    public enum RoleType {
        USER("user"),
        ASSISTANT("assistant"),
        SYSTEM("system"),
        TOOL("tool");

        @JsonValue
        private final String role;

        public static RoleType fromRole(String role) {
            for (RoleType value : values()) {
                if (value.role.equals(role)) {
                    return value;
                }
            }
            throw new IllegalArgumentException("Invalid role: " + role);
        }
    }

    @Getter
    @AllArgsConstructor
    public enum MessageType {
        USER_INPUT("USER_INPUT"),
        FINAL_ANSWER("FINAL_ANSWER"),
        TOOL_CALL("TOOL_CALL"),
        TOOL_RESULT("TOOL_RESULT"),
        RETRY_GUIDANCE("RETRY_GUIDANCE"),
        SYSTEM_MESSAGE("SYSTEM_MESSAGE");

        @JsonValue
        private final String value;

        public static MessageType fromValue(String value) {
            if (value == null) {
                return null;
            }
            for (MessageType type : values()) {
                if (type.value.equals(value)) {
                    return type;
                }
            }
            throw new IllegalArgumentException("Invalid message type: " + value);
        }
    }
}
