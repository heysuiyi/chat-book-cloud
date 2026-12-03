package fun.amireux.chat.book.framework.websocket.server;

import fun.amireux.chat.book.framework.common.utils.BeanUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

@Slf4j
@Component
public class WebSocketPublisherImpl implements MessagePublisher {

    private final SessionManager sessionManager;

    public WebSocketPublisherImpl(SessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    private String toPayload(Object message) {
        // Backward-compatible: many callers already pass a pre-serialized JSON string.
        if (message instanceof String) {
            return (String) message;
        }
        return BeanUtil.toJsonString(message);
    }

    @Override
    public void sendToUser(String userId, Object message) {
        WebSocketSession session = sessionManager.getSession(userId);
        if (session != null) {
            send(session, toPayload(message));
        }
    }

    @Override
    public void sendToUserSessions(String userId, Object message) {
        String payload = toPayload(message);
        sessionManager.getSessions(userId).forEach(session -> send(session, payload));
    }

    @Override
    public void broadcast(Object message) {
        String payload = toPayload(message);
        sessionManager.getAllSessions().forEach(session -> send(session, payload));
    }

    private void send(WebSocketSession session, String payload) {
        if (session.isOpen()) {
            try {
                session.sendMessage(new TextMessage(payload));
            } catch (Exception e) {
                log.error("发送消息时发生错误: {}", e.getMessage(), e);
            }
        }
    }
}
