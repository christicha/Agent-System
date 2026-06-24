package com.kama.jchatmind.agent.output;

import org.springframework.ai.chat.messages.AssistantMessage;

import java.util.List;

public record ToolCallOutput(
        List<AssistantMessage.ToolCall> toolCalls
) implements AgentOutput {
}
