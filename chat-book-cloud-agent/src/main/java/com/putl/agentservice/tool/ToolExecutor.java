package com.putl.agentservice.tool;

import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class ToolExecutor {

    private final ToolRegistry registry;
    private final ToolAuthorizationService authorization;
    private final ToolApprovalService approvals;
    private final WritingPlanService plans;

    public ToolExecutor(ToolRegistry registry, ToolAuthorizationService authorization,
                        ToolApprovalService approvals, WritingPlanService plans) {
        this.registry = registry;
        this.authorization = authorization;
        this.approvals = approvals;
        this.plans = plans;
    }

    public DraftProposal proposeDraft(String tool, String userId, Integer sessionId, int baseVersion, WritingPlan plan) {
        var definition = requireDraftTool(tool);
        authorization.requireDraftProposal(userId, sessionId, baseVersion, plan);
        String id = approvals.request(userId, definition.name(), sessionId, baseVersion,
                JsonUtil.getObjectMapper().valueToTree(plan));
        return new DraftProposal(id, definition.name(), definition.title(), sessionId, plan);
    }

    public AuthorizedDraftRun decideDraft(String userId, Integer sessionId, String id, boolean approved) {
        plans.requireOwnedSession(sessionId, userId);
        var approval = approvals.decide(userId, sessionId, id, approved);
        if (!approved) {
            return null;
        }
        requireDraftTool(approval.tool());
        int version = plans.freezeApprovedDraftPlan(userId, sessionId, approval.baseVersion(), draftPlan(approval));
        return new AuthorizedDraftRun(sessionId, version, id);
    }

    public boolean isApprovalAvailable(String userId, Integer sessionId, String id) {
        return plans.requireOwnedSession(sessionId, userId).getTargetDraftId() == null
                && approvals.isAvailable(userId, sessionId, id);
    }

    public void requireDraftAuthorization(String userId, GenerateDraftRequest request) {
        var approval = approvals.requireApproved(userId, request.getSessionId(), request.getApprovalId());
        requireDraftTool(approval.tool());
        int version = approval.baseVersion() + 1;
        if (!Objects.equals(request.getPlanVersion(), version)
                || request.getGenerationMode() == GenerateDraftRequest.GenerationMode.SECTIONAL) {
            throw new IllegalArgumentException("生成请求与授权的首稿操作不一致");
        }
        authorization.requireApprovedDraft(userId, request.getSessionId(), version, draftPlan(approval));
    }

    private WritingPlan draftPlan(ToolApprovalService.Approval approval) {
        return JsonUtil.getObjectMapper().convertValue(approval.arguments(), WritingPlan.class);
    }

    private ToolRegistry.Definition requireDraftTool(String tool) {
        var definition = registry.require(tool);
        if (!ToolRegistry.START_ARTICLE_DRAFT.equals(definition.name())) {
            throw new IllegalArgumentException("工具授权与当前操作不一致");
        }
        return definition;
    }

    public record DraftProposal(String approvalId, String tool, String title, Integer sessionId, WritingPlan plan) {
    }

    public record AuthorizedDraftRun(Integer sessionId, int planVersion, String approvalId) {
    }
}
