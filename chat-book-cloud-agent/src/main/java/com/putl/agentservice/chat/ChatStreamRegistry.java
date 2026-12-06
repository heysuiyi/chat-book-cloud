package com.putl.agentservice.chat;

import com.putl.agentservice.client.engine.stream.AgentRunControl;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class ChatStreamRegistry {
    private final ConcurrentMap<String, ChatStreamingHandle> activeTasks = new ConcurrentHashMap<>();

    public ChatStreamingHandle register(String userId, Integer sessionId) {
        return register(userId, sessionId, null);
    }

    public ChatStreamingHandle register(String userId, Integer sessionId, String requestId) {
        return register(userId, sessionId, requestId, false);
    }

    public ChatStreamingHandle register(String userId, Integer sessionId, String requestId, boolean editing) {
        var handle = new ChatStreamingHandle(userId, sessionId, requestId, editing);
        var registered = activeTasks.compute(handle.getKey(), (key, previous) -> {
            if (previous == null) return handle;
            if (requestId != null && previous.matches(requestId)) return previous;
            if (editing || previous.editing) throw new IllegalStateException("请等待当前回复结束后再试");
            previous.cancel("Superseded by a newer chat request");
            return handle;
        });
        return registered == handle ? handle : null;
    }

    public ChatStreamingHandle cancel(String userId, Integer sessionId, String reason) {
        return cancel(userId, sessionId, null, reason);
    }

    public ChatStreamingHandle cancel(String userId, Integer sessionId, String requestId, String reason) {
        String key = key(userId, sessionId);
        var handle = activeTasks.get(key);
        if (handle == null || !handle.matches(requestId) || !activeTasks.remove(key, handle)) return null;
        handle.cancel(reason);
        return handle;
    }

    public boolean isCurrent(ChatStreamingHandle handle) {
        return handle != null && activeTasks.get(handle.getKey()) == handle;
    }

    public void complete(ChatStreamingHandle handle) {
        if (handle != null) activeTasks.remove(handle.getKey(), handle);
    }

    private static String key(String userId, Integer sessionId) {
        return "%s:%s".formatted(userId, sessionId);
    }

    public static final class ChatStreamingHandle extends AgentRunControl {
        private final boolean editing;

        private ChatStreamingHandle(String userId, Integer sessionId, String requestId, boolean editing) {
            super(userId, sessionId, requestId);
            this.editing = editing;
        }

        public String getKey() {
            return key(getUserId(), getSessionId());
        }
    }
}
