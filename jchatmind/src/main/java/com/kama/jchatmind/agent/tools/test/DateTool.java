package com.kama.jchatmind.agent.tools.test;

import com.kama.jchatmind.agent.tools.Tool;
import com.kama.jchatmind.agent.tools.ToolResult;
import com.kama.jchatmind.agent.tools.ToolType;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Component
public class DateTool implements Tool {
    @Override
    public String getName() {
        return "dateTool";
    }

    @Override
    public String getDescription() {
        return "Get current date.";
    }

    @Override
    public ToolType getType() {
        return ToolType.FIXED;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Verify that the returned date uses yyyy-MM-dd format.";
    }

    @org.springframework.ai.tool.annotation.Tool(name = "getDate", description = "获取当前日期")
    public ToolResult<String> getDate() {
        return validateFeedback(ToolResult.success(
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")),
                "Date formatted as yyyy-MM-dd."
        ));
    }
}
