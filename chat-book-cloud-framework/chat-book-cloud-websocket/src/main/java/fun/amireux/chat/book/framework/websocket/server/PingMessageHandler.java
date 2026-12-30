package fun.amireux.chat.book.framework.websocket.server;

import fun.amireux.chat.book.framework.websocket.domain.PingMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PingMessageHandler implements MessageHandler<PingMessage> {

    private final MessagePublisher messagePublisher;

    @Override
    public String getType() {
        return "PING";
    }

    @Override
    public Class<PingMessage> getMessageClass() {
        return PingMessage.class;
    }

    @Override
    public void handleMessage(SocketPeer peer, PingMessage message) {
        messagePublisher.sendToSession(peer, "PONG");
    }
}
