package fun.amireux.chat.book.framework.websocket.server;

public interface MessagePublisher {
    /** 只回发到发起请求的连接。连接失效时不能改投同账号的另一个页面。 */
    void sendToSession(SocketPeer peer, Object message);
    /** 已保存的账号级状态，明确通知该账号所有连接。 */
    void sendToUserSessions(String userId, Object message);
    void broadcast(Object message);
}
