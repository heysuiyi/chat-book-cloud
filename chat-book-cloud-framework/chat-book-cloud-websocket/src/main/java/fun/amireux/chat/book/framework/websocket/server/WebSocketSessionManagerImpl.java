package fun.amireux.chat.book.framework.websocket.server;

import org.springframework.stereotype.Service;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class WebSocketSessionManagerImpl implements SessionManager {

    // 连接变化时只替换该用户的快照，流式推送按两个 ID 直接查找。
    private final Map<String, Map<String, WebSocketSession>> sessions = new ConcurrentHashMap<>();

    @Override
    public void register(String userId, WebSocketSession session) {
        sessions.compute(userId, (id, current) -> {
            var updated = current == null ? new HashMap<String, WebSocketSession>() : new HashMap<>(current);
            updated.put(session.getId(), new ConcurrentWebSocketSessionDecorator(session, 10_000, 256 * 1024));
            return Map.copyOf(updated);
        });
    }

    @Override
    public void remove(String userId, WebSocketSession session) {
        sessions.computeIfPresent(userId, (id, current) -> {
            var existing = current.get(session.getId());
            if (!(existing instanceof ConcurrentWebSocketSessionDecorator wrapper)
                    || wrapper.getDelegate() != session) return current;
            if (current.size() == 1) return null;
            var remaining = new HashMap<>(current);
            remaining.remove(session.getId());
            return Map.copyOf(remaining);
        });
    }

    @Override
    public WebSocketSession getSession(SocketPeer peer) {
        return sessions.getOrDefault(peer.userId(), Map.of()).get(peer.connectionId());
    }

    @Override
    public Collection<WebSocketSession> getSessions(String userId) {
        return sessions.getOrDefault(userId, Map.of()).values();
    }

    @Override
    public Collection<WebSocketSession> getAllSessions() {
        return sessions.values().stream().flatMap(connections -> connections.values().stream()).toList();
    }
}
