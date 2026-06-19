package com.kama.jchatmind.agent.tools;

import org.springframework.stereotype.Component;

@Component
public class DirectAnswerTool implements Tool {

    @Override
    public String getName() {
        return "directAnswer";
    }

    @Override
    public String getDescription() {
        return "Answer directly when no external action is needed.";
    }

    @Override
    public ToolType getType() {
        return ToolType.FIXED;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Return a direct-answer signal only when no external tool action is required.";
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "directAnswer",
            description = "Use this when the assistant can answer directly without external tool actions."
    )
    public ToolResult<String> directAnswer() {
        return validateFeedback(ToolResult.success(
                "Answer directly without calling external tools.",
                "Direct-answer decision produced."
        ));
    }
}
