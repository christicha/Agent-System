package com.kama.jchatmind.service;

public interface AgentRunControlService {

    boolean tryStartTurn(String chatSessionId, String turnId);

    boolean isTurnActive(String chatSessionId, String turnId);

    void finishTurn(String chatSessionId, String turnId);

    void requestCancel(String chatSessionId);

    boolean isCancelRequested(String chatSessionId);

    void clearCancel(String chatSessionId);
}
