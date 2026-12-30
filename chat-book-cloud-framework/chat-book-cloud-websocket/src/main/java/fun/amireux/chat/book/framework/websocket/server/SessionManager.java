package fun.amireux.chat.book.framework.websocket.server;

import org.springframework.web.socket.WebSocketSession;

import java.util.Collection;

public interface SessionManager {
    void register(String userId, WebSocketSession session);
    void remove(String userId, WebSocketSession session);
    WebSocketSession getSession(SocketPeer peer);

    Collection<WebSocketSession> getSessions(String userId);
    Collection<WebSocketSession> getAllSessions();
}
