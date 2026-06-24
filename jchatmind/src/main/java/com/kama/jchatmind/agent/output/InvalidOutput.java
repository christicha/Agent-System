package com.kama.jchatmind.agent.output;

public record InvalidOutput(
        String rawOutput,
        String reason,
        boolean retryable,
        String llmAdvice
) implements AgentOutput {
}
