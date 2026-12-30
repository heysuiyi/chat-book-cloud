package com.putl.articleservice.ws;

import com.putl.articleservice.controller.vo.ArticleVO;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import org.springframework.stereotype.Component;

@Component
public class SelectArticleHandler extends AbstractArticleHandler {

    @Override
    public String getType() {
        return "SELECT";
    }

    @Override
    public void handleMessage(SocketPeer peer, ArticleMessage message) {
        if (message.getData() == null || message.getData().getId() == null) return;

        ArticleVO articleVO = articleService.getArticleDetail(message.getData().getId());
        messagePublisher.sendToSession(peer, WebSocketResult.of("SELECT", articleVO));
    }
}
