package com.putl.articleservice.ws;

import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import org.springframework.stereotype.Component;

@Component
public class CacheArticleHandler extends AbstractArticleHandler {

    @Override
    public String getType() {
        return "CACHE";
    }

    @Override
    public void handleMessage(SocketPeer peer, ArticleMessage message) {
        articleCache.put(peer.userId(), message);
        messagePublisher.sendToSession(peer, WebSocketResult.of("CACHE", "已缓存"));
    }
}
