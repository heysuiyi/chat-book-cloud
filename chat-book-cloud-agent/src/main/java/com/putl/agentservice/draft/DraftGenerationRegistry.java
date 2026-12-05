package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.stream.AgentRunControl;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class DraftGenerationRegistry {
    private final ConcurrentMap<String, DraftGenerationHandle> activeTasks = new ConcurrentHashMap<>();

    public DraftGenerationHandle register(String userId, Integer sessionId) {
        return register(userId, sessionId, null);
    }

    public DraftGenerationHandle register(String userId, Integer sessionId, String requestId) {
        var handle = new DraftGenerationHandle(userId, sessionId, requestId);
        var previous = activeTasks.put(handle.getKey(), handle);
        if (previous != null) previous.cancel("Superseded by a newer draft generation request");
        return handle;
    }

    public DraftGenerationHandle registerIfIdle(String userId, Integer sessionId) {
        return registerIfIdle(userId, sessionId, null);
    }

    public DraftGenerationHandle registerIfIdle(String userId, Integer sessionId, String requestId) {
        var handle = new DraftGenerationHandle(userId, sessionId, requestId);
        return activeTasks.putIfAbsent(handle.getKey(), handle) == null ? handle : null;
    }

    public DraftGenerationHandle cancel(String userId, Integer sessionId, String reason) {
        return cancel(userId, sessionId, null, reason);
    }

    public DraftGenerationHandle cancel(String userId, Integer sessionId, String requestId, String reason) {
        String key = key(userId, sessionId);
        var handle = activeTasks.get(key);
        if (handle == null || !handle.matches(requestId) || !activeTasks.remove(key, handle)) return null;
        handle.cancel(reason);
        return handle;
    }

    public boolean isCurrent(DraftGenerationHandle handle) {
        return handle != null && activeTasks.get(handle.getKey()) == handle;
    }

    public void complete(DraftGenerationHandle handle) {
        if (handle != null) activeTasks.remove(handle.getKey(), handle);
    }

    private static String key(String userId, Integer sessionId) {
        return "%s:%s".formatted(userId, sessionId);
    }

    public static final class DraftGenerationHandle extends AgentRunControl {
        private DraftGenerationHandle(String userId, Integer sessionId, String requestId) {
            super(userId, sessionId, requestId);
        }

        public String getKey() {
            return key(getUserId(), getSessionId());
        }
    }
}
