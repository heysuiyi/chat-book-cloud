package com.putl.agentservice.workspace;

import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.articleservice.api.dto.DraftDetailDTO;

import java.util.List;

/** 聊天记录和工作台共用的审批卡片。实际执行只读取服务端冻结的参数。 */
public record DraftProposal(String approvalId, String tool, String title, Integer sessionId, WritingPlan plan,
                            Integer draftVersion, String instruction, Integer candidateVersionNo, Integer planVersion,
                            DraftEditMode editMode, List<Fact> facts, RepairDraftRequest repair, ReviewDraftRequest review,
                            String markdown, ArticleTarget article, PreciseDraftEdit preciseEdit, List<String> projectFileNames) {
    public DraftProposal(String approvalId, String tool, String title, Integer sessionId, WritingPlan plan) {
        this(approvalId, tool, title, sessionId, plan, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public record ArticleTarget(Integer articleId, String title) {
        public static ArticleTarget from(DraftDetailDTO draft) {
            return new ArticleTarget(draft.getArticleId(), draft.getTitle());
        }
    }
}
