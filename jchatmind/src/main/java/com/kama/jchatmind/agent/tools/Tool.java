package com.kama.jchatmind.agent.tools;

public interface Tool {
    int DEFAULT_MAX_RETRY_TIMES = ToolResult.DEFAULT_MAX_RETRY_TIMES;

    String getName();

    String getDescription();

    ToolType getType();

    default int getMaxRetryTimes() {
        return DEFAULT_MAX_RETRY_TIMES;
    }

    default String getFeedbackValidationStrategy() {
        return "Validate the tool result shape, mark retryable failures, and provide concrete advice to the LLM.";
    }

    default <T> ToolResult<T> validateFeedback(ToolResult<T> result) {
        if (result == null) {
            return ToolResult.failure(
                    "Tool returned null result",
                    true,
                    "Retry the tool call. If it keeps returning null, stop and explain the tool failure.",
                    0,
                    getMaxRetryTimes()
            );
        }
        result.setMaxRetryTimes(getMaxRetryTimes());
        if (result.isSuccess()) {
            result.setRetryable(false);
            result.setRetryExhausted(false);
            if (result.getValidationMessage() == null || result.getValidationMessage().isBlank()) {
                result.setValidationMessage(getFeedbackValidationStrategy());
            }
        } else {
            normalizeFailure(result);
        }
        return result;
    }

    default <T> ToolResult<T> validationFailure(String errorMessage, boolean retryable, String llmAdvice) {
        return validateFeedback(ToolResult.failure(errorMessage, retryable, llmAdvice, 0, getMaxRetryTimes()));
    }

    private <T> void normalizeFailure(ToolResult<T> result) {
        int maxRetryTimes = getMaxRetryTimes();
        int retryTimes = Math.max(0, result.getRetryTimes());
        boolean retryExhausted = result.isRetryable() && retryTimes >= maxRetryTimes;
        result.setMaxRetryTimes(maxRetryTimes);
        result.setRetryTimes(retryTimes);
        result.setRetryExhausted(retryExhausted);
        result.setRetryable(result.isRetryable() && !retryExhausted);
        if (result.isRetryable() && (result.getLlmAdvice() == null || result.getLlmAdvice().isBlank())) {
            result.setLlmAdvice("Retry this tool call with corrected inputs. Maximum retry times: " + maxRetryTimes + ".");
        }
    }
}
