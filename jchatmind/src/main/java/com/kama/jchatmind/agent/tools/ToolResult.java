package com.kama.jchatmind.agent.tools;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolResult<T> {
    public static final int DEFAULT_MAX_RETRY_TIMES = 10;

    private boolean success;

    private T result;

    private String errorMessage;

    private boolean retryable;

    private int retryTimes;

    private int maxRetryTimes;

    private boolean retryExhausted;

    private String llmAdvice;

    private String validationMessage;

    public static <T> ToolResult<T> success(T result) {
        return ToolResult.<T>builder()
                .success(true)
                .result(result)
                .retryable(false)
                .retryTimes(0)
                .maxRetryTimes(DEFAULT_MAX_RETRY_TIMES)
                .retryExhausted(false)
                .validationMessage("validated")
                .build();
    }

    public static <T> ToolResult<T> success(T result, String validationMessage) {
        return ToolResult.<T>builder()
                .success(true)
                .result(result)
                .retryable(false)
                .retryTimes(0)
                .maxRetryTimes(DEFAULT_MAX_RETRY_TIMES)
                .retryExhausted(false)
                .validationMessage(validationMessage)
                .build();
    }

    public static <T> ToolResult<T> failure(String errorMessage, boolean retryable, String llmAdvice) {
        return failure(errorMessage, retryable, llmAdvice, 0, DEFAULT_MAX_RETRY_TIMES);
    }

    public static <T> ToolResult<T> failure(String errorMessage,
                                            boolean retryable,
                                            String llmAdvice,
                                            int retryTimes,
                                            int maxRetryTimes) {
        int normalizedMaxRetryTimes = Math.max(0, maxRetryTimes);
        int normalizedRetryTimes = Math.max(0, retryTimes);
        boolean exhausted = retryable && normalizedRetryTimes >= normalizedMaxRetryTimes;
        return ToolResult.<T>builder()
                .success(false)
                .errorMessage(errorMessage)
                .retryable(retryable && !exhausted)
                .retryTimes(normalizedRetryTimes)
                .maxRetryTimes(normalizedMaxRetryTimes)
                .retryExhausted(exhausted)
                .llmAdvice(llmAdvice)
                .build();
    }

    public boolean canRetry() {
        return !success && retryable && !retryExhausted && retryTimes < maxRetryTimes;
    }
}
