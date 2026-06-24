package com.kama.jchatmind.agent.output;

public sealed interface AgentOutput permits ToolCallOutput, FinalAnswerOutput, InvalidOutput {
}
