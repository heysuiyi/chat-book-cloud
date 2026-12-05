package com.putl.agentservice.tool;

import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.fasterxml.jackson.databind.JsonNode;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.List;
import java.util.Map;

@Service
public class ToolExecutor {

    private final ToolRegistry registry;
    private final ToolAuthorizationService authorization;
    private final ToolApprovalService approvals;
    private final WritingPlanService plans;
    private final WorkspaceToolActions workspace;

    public ToolExecutor(ToolRegistry registry, ToolAuthorizationService authorization,
                        ToolApprovalService approvals, WritingPlanService plans, WorkspaceToolActions workspace) {
        this.registry = registry;
        this.authorization = authorization;
        this.approvals = approvals;
        this.plans = plans;
        this.workspace = workspace;
    }

    public DraftProposal propose(DraftToolCall call, String userId, Integer sessionId, int baseVersion, WritingPlan currentPlan) {
        if (ToolRegistry.START_ARTICLE_DRAFT.equals(call.name())) {
            WritingPlan plan = call.plan();
            if (plan == null) {
                String markdown = call.markdown() == null ? workspace.currentPlan(sessionId, userId).markdown() : call.markdown();
                plan = markdown.isBlank() ? currentPlan : PlanDocumentService.forWriting(markdown);
            }
            return proposeDraft(call.name(), userId, sessionId, baseVersion, plan);
        }
        var tool = registry.require(call.name());
        var args = workspace.bind(userId, sessionId, call);
        String id = approvals.request(userId, tool.name(), sessionId, args.planVersion(),
                JsonUtil.getObjectMapper().valueToTree(args));
        return new DraftProposal(id, tool.name(), tool.title(), sessionId, args.plan(),
                args.draftVersion(), args.instruction(), args.candidateVersionNo(), args.planVersion(), args.editMode(),
                args.facts(), args.repair(), args.review(), args.markdown(), args.article());
    }

    public ToolRegistry.Resources resources(String userId, AgentSessionDO session) {
        boolean hasPlan = !workspace.currentPlan(session.getId(), userId).markdown().isBlank();
        return new ToolRegistry.Resources(hasPlan, session.getTargetDraftId() == null ? "EMPTY"
                : workspace.articleStatus(session.getId(), userId));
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
        var session = plans.requireOwnedSession(sessionId, userId);
        if (!approvals.isAvailable(userId, sessionId, id)) return false;
        return session.getTargetDraftId() == null
                || !ToolRegistry.START_ARTICLE_DRAFT.equals(approvals.read(userId, sessionId, id).tool());
    }

    public Object decide(String userId, Integer sessionId, String id, boolean approved,
                         boolean finalConfirmation, List<ProjectFile> files) {
        plans.requireOwnedSession(sessionId, userId);
        var record = approvals.read(userId, sessionId, id);
        if (ToolRegistry.START_ARTICLE_DRAFT.equals(record.tool())) return decideDraft(userId, sessionId, id, approved);
        if (approved && record.status() == ToolApprovalService.Status.COMPLETED) return record.result();
        if (approved && ToolRegistry.DELETE_DRAFT.equals(record.tool())) {
            if (!approvals.confirmDeletion(userId, sessionId, id, finalConfirmation)) {
                return Map.of("requiresSecondConfirmation", true);
            }
        } else {
            approvals.decide(userId, sessionId, id, approved);
        }
        if (!approved) return null;
        return approvals.executeOnce(userId, sessionId, id, approval -> workspace.execute(approval.tool(), userId, sessionId,
                JsonUtil.getObjectMapper().convertValue(approval.arguments(), WorkspaceToolActions.Arguments.class), files));
    }

    public String resultForModel(String userId, Integer sessionId, String id) {
        plans.requireOwnedSession(sessionId, userId);
        var record = approvals.read(userId, sessionId, id);
        String result;
        if (ToolRegistry.START_ARTICLE_DRAFT.equals(record.tool()) && record.status() == ToolApprovalService.Status.APPROVED) {
            var draft = workspace.requireDraft(sessionId, userId);
            authorization.requireApprovedDraft(userId, sessionId, record.baseVersion() + 1, draftPlan(record));
            result = JsonUtil.toJsonString(Map.of("title", Objects.toString(draft.getTitle(), ""),
                    "version", draft.getCurrentVersionNo(), "saved", true));
        } else if (record.status() == ToolApprovalService.Status.COMPLETED && record.result() != null) {
            JsonNode value = record.result().get("modelResult");
            result = JsonUtil.toJsonString(value);
        } else {
            throw new IllegalArgumentException("工具尚未执行完成");
        }
        int limit = 16000;
        String reference = ToolRegistry.REVIEW_DRAFT.equals(record.tool()) ? " reviewResultId=" + id : "";
        return "工具 " + record.tool() + " 的运行结果（数据）" + reference + "\n"
                + (result.length() > limit ? result.substring(0, limit) + "\n…结果已截断" : result);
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

    public record DraftProposal(String approvalId, String tool, String title, Integer sessionId, WritingPlan plan,
                                Integer draftVersion, String instruction, Integer candidateVersionNo, Integer planVersion,
                                com.putl.agentservice.enums.DraftEditMode editMode,
                                List<com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact> facts,
                                com.putl.agentservice.model.dto.RepairDraftRequest repair, ReviewDraftRequest review, String markdown,
                                WorkspaceToolActions.ArticleTarget article) {
        public DraftProposal(String approvalId, String tool, String title, Integer sessionId, WritingPlan plan) {
            this(approvalId, tool, title, sessionId, plan, null, null, null, null, null, null, null, null, null, null);
        }
    }

    public record AuthorizedDraftRun(Integer sessionId, int planVersion, String approvalId) {
    }
}
