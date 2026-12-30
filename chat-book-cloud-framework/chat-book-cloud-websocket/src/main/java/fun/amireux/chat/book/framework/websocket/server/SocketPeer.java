package fun.amireux.chat.book.framework.websocket.server;

/** 由已建立的连接提供，不能从客户端的 JSON 读取。可随异步任务传递。 */
public record SocketPeer(String userId, String connectionId) {}
