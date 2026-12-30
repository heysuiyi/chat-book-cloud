package com.putl.articleservice.ws;

import com.putl.articleservice.controller.vo.ArticleCommandResult;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import org.springframework.stereotype.Component;

@Component
public class SaveArticleHandler extends AbstractArticleHandler {

    @Override
    public String getType() {
        return "SAVE_DRAFT";
    }

    @Override
    public void handleMessage(SocketPeer peer, ArticleMessage message) {
        if (message.getData() == null) return;

        ArticleCommandResult result = articleService.saveDraft(message.getData());
        message.getData().setId(result.getArticleId());
        message.getData().setStatus(result.getStatus());
        message.getData().setUpdatedAt(result.getUpdatedAt());
        articleCache.put(peer.userId(), message);
        messagePublisher.sendToSession(peer, WebSocketResult.of("SAVE_DRAFT", result, message.getRequestId()));
    }
}
