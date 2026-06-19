package com.kama.jchatmind.agent.tools.test;

import com.kama.jchatmind.agent.tools.Tool;
import com.kama.jchatmind.agent.tools.ToolResult;
import com.kama.jchatmind.agent.tools.ToolType;
import org.springframework.stereotype.Component;

@Component
public class CityTool implements Tool {
    @Override
    public String getName() {
        return "cityTool";
    }

    @Override
    public String getDescription() {
        return "Get current city.";
    }

    @Override
    public ToolType getType() {
        return ToolType.FIXED;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Verify that the returned city text is present.";
    }

    @org.springframework.ai.tool.annotation.Tool(name = "getCity", description = "获取当前城市")
    public ToolResult<String> getCity() {
        return validateFeedback(ToolResult.success("深圳", "City value is non-empty."));
    }
}
