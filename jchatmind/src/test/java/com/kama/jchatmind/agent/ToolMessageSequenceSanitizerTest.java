package com.kama.jchatmind.agent;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ToolMessageSequenceSanitizerTest {

    @Test
    void removesAssistantToolCallsWhenAnyResponseIsMissing() {
        AssistantMessage assistant = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(
                        new AssistantMessage.ToolCall("call-1", "function", "weather", "{}"),
                        new AssistantMessage.ToolCall("call-2", "function", "weather", "{}")
                ))
                .build();
        ToolResponseMessage oneResponse = ToolResponseMessage.builder()
                .responses(List.of(
                        new ToolResponseMessage.ToolResponse("call-1", "weather", "{}")
                ))
                .build();
        UserMessage nextUserMessage = new UserMessage("query another city");

        List<Message> sanitized = ToolMessageSequenceSanitizer.sanitize(
                List.of(assistant, oneResponse, nextUserMessage)
        );

        assertEquals(List.of(nextUserMessage), sanitized);
    }

    @Test
    void keepsCompleteToolCallSequence() {
        AssistantMessage assistant = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(
                        new AssistantMessage.ToolCall("call-1", "function", "weather", "{}"),
                        new AssistantMessage.ToolCall("call-2", "function", "weather", "{}")
                ))
                .build();
        ToolResponseMessage responses = ToolResponseMessage.builder()
                .responses(List.of(
                        new ToolResponseMessage.ToolResponse("call-1", "weather", "{}"),
                        new ToolResponseMessage.ToolResponse("call-2", "weather", "{}")
                ))
                .build();

        List<Message> sanitized = ToolMessageSequenceSanitizer.sanitize(List.of(assistant, responses));

        assertEquals(List.of(assistant, responses), sanitized);
    }

    @Test
    void removesFailedToolSequenceFromPersistedMemory() {
        AssistantMessage assistant = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(
                        new AssistantMessage.ToolCall("call-1", "function", "weather", "{}")
                ))
                .build();
        ToolResponseMessage failedResponse = ToolResponseMessage.builder()
                .responses(List.of(
                        new ToolResponseMessage.ToolResponse(
                                "call-1",
                                "weather",
                                "{\"success\":false,\"retryable\":false}"
                        )
                ))
                .build();
        UserMessage nextQuestion = new UserMessage("query city B weather");

        List<Message> sanitized = ToolMessageSequenceSanitizer.sanitizePersisted(
                List.of(assistant, failedResponse, nextQuestion)
        );

        assertEquals(List.of(nextQuestion), sanitized);
    }
}
