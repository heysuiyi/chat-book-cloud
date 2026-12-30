package com.putl.articleservice.ws;

import com.putl.articleservice.service.ArticleService;
import fun.amireux.chat.book.framework.websocket.server.MessageHandler;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import jakarta.annotation.Resource;

public abstract class AbstractArticleHandler implements MessageHandler<ArticleMessage> {

    @Resource
    protected ArticleSessionCache articleCache;
    
    @Resource
    protected MessagePublisher messagePublisher;
    
    @Resource
    protected ArticleService articleService;

    @Override
    public Class<ArticleMessage> getMessageClass() {
        return ArticleMessage.class;
    }

}
