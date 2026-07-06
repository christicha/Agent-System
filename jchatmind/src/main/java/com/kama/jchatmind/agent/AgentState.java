package com.kama.jchatmind.agent;

public enum AgentState {
    IDLE,  // 空闲
    PLANNING,  // 计划中
    THINKING,  // 思考中
    EXECUTING, // 执行中
    ANSWER_READY, // 答案已生成，等待状态机统一结束本轮
    FINISHED,  // 正常结束
    ERROR  // 错误结束
}
