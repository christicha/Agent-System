package com.kama.jchatmind.service;

public interface AgentRunControlService {

    void requestCancel(String chatSessionId);

    boolean isCancelRequested(String chatSessionId);

    void clearCancel(String chatSessionId);
}
