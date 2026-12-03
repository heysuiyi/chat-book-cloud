package fun.amireux.chat.book.framework.websocket.server;

import org.springframework.stereotype.Service;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class WebSocketSessionManagerImpl implements SessionManager {

    private final Map<String, List<WebSocketSession>> sessions = new ConcurrentHashMap<>();

    @Override
    public void register(String userId, WebSocketSession session) {
        sessions.compute(userId, (id, current) -> {
            List<WebSocketSession> updated = current == null ? new ArrayList<>() : new ArrayList<>(current);
            updated.removeIf(existing -> existing.getId().equals(session.getId()));
            updated.add(new ConcurrentWebSocketSessionDecorator(session, 10_000, 256 * 1024));
            return List.copyOf(updated);
        });
    }

    @Override
    public void remove(String userId, WebSocketSession session) {
        sessions.computeIfPresent(userId, (id, current) -> {
            List<WebSocketSession> remaining = current.stream()
                    .filter(existing -> !existing.getId().equals(session.getId()))
                    .toList();
            return remaining.isEmpty() ? null : remaining;
        });
    }

    @Override
    public WebSocketSession getSession(String userId) {
        return latestOpenSession(sessions.getOrDefault(userId, List.of()));
    }

    @Override
    public Collection<WebSocketSession> getSessions(String userId) {
        return sessions.getOrDefault(userId, List.of());
    }

    @Override
    public Collection<WebSocketSession> getAllSessions() {
        return sessions.values().stream().map(this::latestOpenSession).filter(Objects::nonNull).toList();
    }

    private WebSocketSession latestOpenSession(List<WebSocketSession> userSessions) {
        for (int index = userSessions.size() - 1; index >= 0; index--) {
            WebSocketSession session = userSessions.get(index);
            if (session.isOpen()) {
                return session;
            }
        }
        return null;
    }
}
