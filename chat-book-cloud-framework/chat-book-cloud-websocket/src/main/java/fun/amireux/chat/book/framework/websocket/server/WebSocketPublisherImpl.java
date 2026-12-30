package fun.amireux.chat.book.framework.websocket.server;

import fun.amireux.chat.book.framework.common.utils.BeanUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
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
    public void sendToSession(SocketPeer peer, Object message) {
        WebSocketSession session = sessionManager.getSession(peer);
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
                log.warn("WebSocket send failed, connectionId={}", session.getId(), e);
                // 让接收端及时感知写失败，重新建立连接。
                try {
                    session.close(CloseStatus.SERVER_ERROR);
                } catch (Exception closeError) {
                    log.debug("WebSocket close failed, connectionId={}", session.getId(), closeError);
                }
            }
        }
    }
}
