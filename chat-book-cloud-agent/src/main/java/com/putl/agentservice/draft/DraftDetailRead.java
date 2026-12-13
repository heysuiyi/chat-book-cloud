package com.putl.agentservice.draft;

import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.workspace.WritingResources;

import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;

import java.util.function.LongConsumer;

/** 测量一次 Article 客户端调用，资源校验仍由各业务入口负责。 */
public final class DraftDetailRead {
    private DraftDetailRead() {
    }

    public static boolean boundTo(AgentSessionDO session, DraftDetailDTO draft) {
        return draft != null && session.getTargetDraftId() != null
                && session.getTargetDraftId().equals(draft.getDraftId())
                && session.getUserId() != null && session.getUserId().equals(draft.getUserId())
                && draft.getCurrentVersionNo() != null && draft.getCurrentVersionNo() > 0;
    }

    public static boolean readable(AgentSessionDO session, DraftDetailDTO draft) {
        return boundTo(session, draft) && WritingResources.DraftState.fromArticleStatus(draft.getStatus()).isReadable();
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
