package com.putl.agentservice.tool;

import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.DraftProposal.ArticleTarget;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import lombok.Builder;

import java.util.List;

/** Redis 审批快照。既有审批可跨版本确认，对外卡片只展示允许公开的字段。 */
@Builder
record ApprovalArguments(int planVersion, Integer draftId, Integer draftVersion, WritingPlan plan,
                         String instruction, DraftEditMode editMode, Integer candidateVersionNo,
                         List<Fact> facts, RepairDraftRequest repair, ReviewDraftRequest review, String markdown,
                         ArticleTarget article, PreciseDraftEdit preciseEdit) {

    static ApprovalArguments forPlan(int version, String markdown) {
        return builder().planVersion(version).markdown(markdown).build();
    }

    static ApprovalArgumentsBuilder forDraft(int planVersion, DraftDetailDTO draft) {
        return builder().planVersion(planVersion).draftId(draft.getDraftId())
                .draftVersion(draft.getCurrentVersionNo()).article(ArticleTarget.from(draft));
    }

    DraftProposal proposal(String id, WritingTool tool, int sessionId) {
        return new DraftProposal(id, tool.id(), tool.title(), sessionId, plan, draftVersion, instruction,
                candidateVersionNo, planVersion, editMode, facts, repair, review, markdown, article, preciseEdit);
    }
}
