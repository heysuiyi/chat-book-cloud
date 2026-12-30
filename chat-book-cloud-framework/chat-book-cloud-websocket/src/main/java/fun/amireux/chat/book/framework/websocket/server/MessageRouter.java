package fun.amireux.chat.book.framework.websocket.server;

public interface MessageRouter {
    void route(SocketPeer peer, String rawMessage);
}
