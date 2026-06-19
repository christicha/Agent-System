package com.kama.jchatmind.agent.tools;

import org.springframework.stereotype.Component;

@Component
public class TerminateTool implements Tool {

    @Override
    public String getName() {
        return "terminate";
    }

    @Override
    public String getDescription() {
        return "Terminate the agent loop when the task is complete.";
    }

    @Override
    public ToolType getType() {
        return ToolType.FIXED;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Return a termination signal only after the agent task is complete.";
    }

    @org.springframework.ai.tool.annotation.Tool(name = "terminate", description = "任务已经完成时调用该工具")
    public ToolResult<String> terminate() {
        return validateFeedback(ToolResult.success("Agent loop can terminate.", "Termination signal created."));
    }
}
