package com.putl.agentservice.draft;

import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;

import java.util.function.LongConsumer;

/** 测量一次 Article 客户端调用，资源校验仍由各业务入口负责。 */
public final class DraftDetailRead {
    private DraftDetailRead() {
    }

    public static CommonResult<DraftDetailDTO> fetch(ArticleClient articles, Integer draftId, LongConsumer elapsedNanos) {
        long start = System.nanoTime();
        try {
            return articles.getDraftDetail(draftId);
        } finally {
            elapsedNanos.accept(System.nanoTime() - start);
        }
    }
}
