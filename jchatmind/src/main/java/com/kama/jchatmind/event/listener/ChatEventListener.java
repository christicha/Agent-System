package com.kama.jchatmind.event.listener;

import com.kama.jchatmind.agent.JChatMind;
import com.kama.jchatmind.agent.JChatMindFactory;
import com.kama.jchatmind.event.ChatEvent;
import lombok.AllArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.concurrent.locks.ReentrantLock;

@Component
@AllArgsConstructor
public class ChatEventListener {

    private static final int SESSION_LOCK_COUNT = 256;
    private static final ReentrantLock[] SESSION_LOCKS = createSessionLocks();

    private final JChatMindFactory jChatMindFactory;

    @Async
    @EventListener
    public void handle(ChatEvent event) {
        ReentrantLock lock = sessionLock(event.getSessionId());
        lock.lock();
        try {
            JChatMind jChatMind = jChatMindFactory.create(
                    event.getAgentId(),
                    event.getSessionId(),
                    event.getUserInput(),
                    event.getTurnId()
            );
            jChatMind.run();
        } finally {
            lock.unlock();
        }
    }

    private static ReentrantLock[] createSessionLocks() {
        ReentrantLock[] locks = new ReentrantLock[SESSION_LOCK_COUNT];
        for (int index = 0; index < locks.length; index++) {
            locks[index] = new ReentrantLock();
        }
        return locks;
    }

    private ReentrantLock sessionLock(String sessionId) {
        int hash = sessionId == null ? 0 : sessionId.hashCode();
        return SESSION_LOCKS[Math.floorMod(hash, SESSION_LOCK_COUNT)];
    }
}
