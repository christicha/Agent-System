package com.kama.jchatmind.agent.output;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.util.StringUtils;

import java.util.List;

public class AgentOutputClassifier {

    public AgentOutput classify(AssistantMessage message) {
        if (message == null) {
            return invalid("", "Assistant message is null");
        }

        List<AssistantMessage.ToolCall> toolCalls = message.getToolCalls();
        if (toolCalls != null && !toolCalls.isEmpty()) {
            return new ToolCallOutput(toolCalls);
        }

        String text = message.getText();
        if (StringUtils.hasText(text)) {
            return new FinalAnswerOutput(text);
        }

        return invalid("", "Assistant message contains neither text nor tool calls");
    }

    private InvalidOutput invalid(String rawOutput, String reason) {
        return new InvalidOutput(rawOutput, reason, true, "Return a final answer or call an available tool.");
    }
}
