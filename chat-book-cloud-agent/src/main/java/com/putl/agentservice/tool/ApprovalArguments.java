package com.putl.agentservice.tool;

import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProjectFile;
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

/** 绑定到服务端版本的命令。可立即提交，也可序列化为兼容既有记录的审批快照。 */
@Builder(toBuilder = true)
record ApprovalArguments(int planVersion, Integer draftId, Integer draftVersion, WritingPlan plan,
                         String instruction, DraftEditMode editMode, Integer candidateVersionNo,
                         List<Fact> facts, RepairDraftRequest repair, ReviewDraftRequest review, String markdown,
                         ArticleTarget article, PreciseDraftEdit preciseEdit, List<ProjectFile> projectFiles) {

    static ApprovalArguments forPlan(int version, String markdown) {
        return builder().planVersion(version).markdown(markdown).build();
    }

    static ApprovalArgumentsBuilder forDraft(int planVersion, DraftDetailDTO draft) {
        return builder().planVersion(planVersion).draftId(draft.getDraftId())
                .draftVersion(draft.getCurrentVersionNo()).article(ArticleTarget.from(draft));
    }

    DraftProposal proposal(String id, WritingTool tool, int sessionId) {
        return new DraftProposal(id, tool.id(), tool.title(), sessionId, plan, draftVersion, instruction,
                candidateVersionNo, planVersion, editMode, facts, repair, review, markdown, article, preciseEdit,
                projectFiles == null ? null : projectFiles.stream().map(ProjectFile::path).toList());
    }
}
