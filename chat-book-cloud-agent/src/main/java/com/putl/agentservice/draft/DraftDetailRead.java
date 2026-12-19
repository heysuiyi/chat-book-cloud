package com.putl.agentservice.draft;

import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.workspace.WritingResources;

import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;

import java.util.function.LongConsumer;

/** 按会话当前的作者、草稿和文章校验稿件，同一文章可由多个会话访问。 */
public final class DraftDetailRead {
    private DraftDetailRead() {
    }

    public static boolean boundTo(AgentSessionDO session, DraftDetailDTO draft) {
        return session != null && draft != null && session.getTargetDraftId() != null
                && session.getTargetDraftId().equals(draft.getDraftId())
                && (session.getTargetArticleId() == null || session.getTargetArticleId().equals(draft.getArticleId()))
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
