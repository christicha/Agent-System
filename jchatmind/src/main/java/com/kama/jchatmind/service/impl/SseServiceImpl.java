package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.message.SseMessage;
import com.kama.jchatmind.service.SseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Service
@Slf4j
public class SseServiceImpl implements SseService {

    private final ConcurrentMap<String, SseEmitter> clients = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;

    @Value("${sse.connection-timeout-ms:0}")
    private long connectionTimeoutMs;

    public SseServiceImpl(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public SseEmitter connect(String chatSessionId) {
        long timeout = connectionTimeoutMs <= 0 ? Long.MAX_VALUE : connectionTimeoutMs;
        SseEmitter emitter = new SseEmitter(timeout);
        SseEmitter previous = clients.put(chatSessionId, emitter);
        if (previous != null) {
            completeQuietly(previous);
        }

        try {
            emitter.send(SseEmitter.event()
                    .name("init")
                    .reconnectTime(3000)
                    .data("connected")
            );
        } catch (IOException e) {
            removeDisconnectedClient(chatSessionId, emitter);
            log.debug("SSE client disconnected during initialization: sessionId={}", chatSessionId);
        }

        emitter.onCompletion(() -> clients.remove(chatSessionId, emitter));
        emitter.onTimeout(() -> clients.remove(chatSessionId, emitter));
        emitter.onError(error -> clients.remove(chatSessionId, emitter));

        return emitter;
    }

    @Override
    public void send(String chatSessionId, SseMessage message) {
        SseEmitter emitter = clients.get(chatSessionId);
        if (emitter == null) {
            log.debug("Skip SSE message because client is disconnected: sessionId={}, type={}",
                    chatSessionId, message.getType());
            return;
        }
        try {
            String sseMessageStr = objectMapper.writeValueAsString(message);
            emitter.send(SseEmitter.event()
                    .name("message")
                    .data(sseMessageStr)
            );
        } catch (Exception e) {
            removeDisconnectedClient(chatSessionId, emitter);
            log.debug("SSE send failed because client disconnected: sessionId={}", chatSessionId);
        }
    }

    @Scheduled(fixedDelayString = "${sse.heartbeat-interval-ms:15000}")
    public void sendHeartbeat() {
        for (Map.Entry<String, SseEmitter> client : clients.entrySet()) {
            String chatSessionId = client.getKey();
            SseEmitter emitter = client.getValue();
            try {
                emitter.send(SseEmitter.event()
                        .name("heartbeat")
                        .comment("keep-alive")
                        .data(""));
            } catch (Exception e) {
                removeDisconnectedClient(chatSessionId, emitter);
                log.debug("Removed disconnected SSE client during heartbeat: sessionId={}",
                        chatSessionId);
            }
        }
    }

    private void removeDisconnectedClient(String chatSessionId, SseEmitter emitter) {
        clients.remove(chatSessionId, emitter);
    }

    private void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Exception e) {
            log.debug("SSE connection was already closed while replacing it");
        }
    }
}
