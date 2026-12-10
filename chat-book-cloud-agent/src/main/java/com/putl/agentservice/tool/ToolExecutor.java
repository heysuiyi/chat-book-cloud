package com.putl.agentservice.tool;

import com.putl.agentservice.chat.ToolActivityUpdates;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.fasterxml.jackson.databind.JsonNode;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.function.LongConsumer;
import java.util.List;
import java.util.Map;

@Service
public class ToolExecutor {

    private final WebSearch webSearch;
    private final ToolRegistry registry;
    private final ToolAuthorizationService authorization;
    private final ToolApprovalService approvals;
    private final WritingPlanService plans;
    private final WorkspaceToolActions workspace;
    private final ToolActivityUpdates activity;

    public ToolExecutor(ToolRegistry registry, ToolAuthorizationService authorization,
                        ToolApprovalService approvals, WritingPlanService plans, WorkspaceToolActions workspace,
                        ToolActivityUpdates activity, WebSearch webSearch) {
        this.webSearch = webSearch;
        this.registry = registry;
        this.authorization = authorization;
        this.approvals = approvals;
        this.plans = plans;
        this.workspace = workspace;
        this.activity = activity;
    }

    /** Only an explicit author-entered query can leave the workspace. */
    public List<WebSearch.Hit> searchWeb(String userId, Integer sessionId, String query) {
        authorization.requireOwnedSession(userId, sessionId);
        return webSearch.search(query);
    }

    public DraftProposal propose(DraftToolCall call, String userId, Integer sessionId, LongConsumer elapsedNanos) {
        var tool = registry.require(call.name());
        if (DraftTools.START_ARTICLE_DRAFT.equals(tool.name())) {
            // 使用同一份文档快照冻结素材和来源版本。版本 0 表示直接使用对话里的素材。
            var document = workspace.currentPlan(sessionId, userId);
            String markdown = document.version() > 0 ? document.markdown() : call.markdown();
            WritingPlan plan = markdown == null ? null : PlanDocumentService.forWriting(markdown);
            return proposeDraft(tool, userId, sessionId, document.version(), plan);
        }
        var args = workspace.bind(userId, sessionId, call, elapsedNanos);
        String id = approvals.request(userId, tool.name(), sessionId, args.planVersion(),
                JsonUtil.getObjectMapper().valueToTree(args));
        return new DraftProposal(id, tool.name(), tool.title(), sessionId, args.plan(),
                args.draftVersion(), args.instruction(), args.candidateVersionNo(), args.planVersion(), args.editMode(),
                args.facts(), args.repair(), args.review(), args.markdown(), args.article(), args.preciseEdit());
    }

    public WorkspaceToolActions.DraftPreflight preflight(String userId, AgentSessionDO session, DraftDetailDTO toolResultDraft,
                                                        LongConsumer elapsedNanos) {
        return workspace.preflight(userId, session, toolResultDraft, elapsedNanos);
    }

    private DraftProposal proposeDraft(ToolRegistry.Definition tool, String userId, Integer sessionId, int planVersion, WritingPlan plan) {
        authorization.requireDraftProposal(userId, sessionId, plan);
        String id = approvals.request(userId, tool.name(), sessionId, planVersion,
                JsonUtil.getObjectMapper().valueToTree(plan));
        return new DraftProposal(id, tool.name(), tool.title(), sessionId, plan,
                null, null, null, planVersion, null, null, null, null, null, null, null);
    }

    public AuthorizedDraftRun decideDraft(String userId, Integer sessionId, String id, boolean approved) {
        plans.requireOwnedSession(sessionId, userId);
        var approval = approvals.decide(userId, sessionId, id, approved);
        if (!approved) {
            activity.update(userId, sessionId, id, "rejected", null);
            return null;
        }
        requireDraftTool(approval.tool());
        activity.update(userId, sessionId, id, "approved", null);
        return new AuthorizedDraftRun(sessionId, id);
    }

    public boolean isApprovalAvailable(String userId, Integer sessionId, String id) {
        var session = plans.requireOwnedSession(sessionId, userId);
        if (!approvals.isAvailable(userId, sessionId, id)) return false;
        if (session.getTargetDraftId() == null) return true;
        var tool = approvals.read(userId, sessionId, id).tool();
        return !DraftTools.START_ARTICLE_DRAFT.equals(tool) && !PlanTools.writesPlan(tool);
    }

    public ToolApprovalService.ApprovalState status(String userId, Integer sessionId, String id) {
        plans.requireOwnedSession(sessionId, userId);
        return approvals.status(userId, sessionId, id);
    }

    public Object decide(String userId, Integer sessionId, String id, boolean approved,
                         boolean finalConfirmation, List<ProjectFile> files) {
        plans.requireOwnedSession(sessionId, userId);
        var record = approvals.read(userId, sessionId, id);
        if (DraftTools.START_ARTICLE_DRAFT.equals(record.tool())) return decideDraft(userId, sessionId, id, approved);
        if (approved && record.status() == ToolApprovalService.Status.COMPLETED) {
            activity.update(userId, sessionId, id, "completed", null);
            return record.result();
        }
        if (approved && record.status() == ToolApprovalService.Status.RUNNING
                && ToolApprovalService.supportsReceiptRecovery(record)) {
            var result = approvals.recoverRunningReceipt(userId, sessionId, id,
                    approval -> workspace.recoverReceipt(approval.tool(), userId, sessionId, workspaceArguments(approval), id));
            activity.update(userId, sessionId, id, "completed", null);
            return result;
        }
        if (approved && ArticleTools.DELETE_DRAFT.equals(record.tool())) {
            if (!approvals.confirmDeletion(userId, sessionId, id, finalConfirmation)) {
                return Map.of("requiresSecondConfirmation", true);
            }
        } else {
            approvals.decide(userId, sessionId, id, approved);
        }
        if (!approved) {
            activity.update(userId, sessionId, id, "rejected", null);
            return null;
        }
        activity.update(userId, sessionId, id, "approved", null);
        var result = approvals.executeOnce(userId, sessionId, id, (approval, control) -> {
            activity.update(userId, sessionId, id, "running", null);
            try {
                return workspace.execute(approval.tool(), userId, sessionId,
                        workspaceArguments(approval), files, id, control);
            } catch (RuntimeException ex) {
                activity.update(userId, sessionId, id, "failed", "执行失败，可重新确认后重试");
                throw ex;
            }
        });
        activity.update(userId, sessionId, id, "completed", null);
        return result;
    }

    public boolean stopRepair(String userId, Integer sessionId, String id) {
        plans.requireOwnedSession(sessionId, userId);
        return approvals.stopRepair(userId, sessionId, id);
    }

    public void updateDraftActivity(String userId, GenerateDraftRequest request, String status, String detail) {
        if (request != null && request.getApprovalId() != null) {
            activity.update(userId, request.getSessionId(), request.getApprovalId(), status, detail);
        }
    }

    private WorkspaceToolActions.Arguments workspaceArguments(ToolApprovalService.Approval approval) {
        return JsonUtil.getObjectMapper().convertValue(approval.arguments(), WorkspaceToolActions.Arguments.class);
    }

    public ToolResult resultForModel(String userId, Integer sessionId, String id, LongConsumer elapsedNanos) {
        plans.requireOwnedSession(sessionId, userId);
        var record = approvals.read(userId, sessionId, id);
        String result;
        DraftDetailDTO draft = null;
        if (DraftTools.START_ARTICLE_DRAFT.equals(record.tool()) && record.status() == ToolApprovalService.Status.APPROVED) {
            draft = workspace.requireDraft(sessionId, userId, elapsedNanos);
            if (!ToolRegistry.DraftState.fromArticleStatus(draft.getStatus()).isReadable()) {
                throw new IllegalArgumentException("当前稿件不可读取");
            }
            result = JsonUtil.toJsonString(Map.of("title", Objects.toString(draft.getTitle(), ""),
                    "version", draft.getCurrentVersionNo(), "saved", true));
        } else if (record.status() == ToolApprovalService.Status.COMPLETED && record.result() != null) {
            JsonNode value = record.result().get("modelResult");
            result = JsonUtil.toJsonString(value);
        } else {
            throw new IllegalArgumentException("工具尚未执行完成");
        }
        int limit = 16000;
        // 修改工具需要完整计划，截断正文可能导致未修改的章节在整篇保存时丢失。
        if (result.length() > limit && !registry.returnsPlanDocument(record.tool())) {
            result = result.substring(0, limit) + "\n…结果已截断";
        }
        String reference = DraftTools.REVIEW_DRAFT.equals(record.tool()) ? " reviewResultId=" + id : "";
        return new ToolResult("工具 " + record.tool() + " 的运行结果（数据）" + reference + "\n" + result, draft);
    }

    public ApprovedDraftMaterial approvedDraftMaterial(String userId, GenerateDraftRequest request) {
        var approval = approvals.requireApproved(userId, request.getSessionId(), request.getApprovalId());
        requireDraftTool(approval.tool());
        if (request.getGenerationMode() == GenerateDraftRequest.GenerationMode.SECTIONAL) {
            throw new IllegalArgumentException("生成请求与授权的首稿操作不一致");
        }
        return new ApprovedDraftMaterial(draftPlan(approval), approval.baseVersion());
    }

    public void requireCurrentDraftPlan(String userId, Integer sessionId, int sourcePlanVersion) {
        if (workspace.currentPlan(sessionId, userId).version() != sourcePlanVersion) {
            throw new IllegalArgumentException("写作计划已变化，请重新确认生成首稿");
        }
    }

    private WritingPlan draftPlan(ToolApprovalService.Approval approval) {
        return JsonUtil.getObjectMapper().convertValue(approval.arguments(), WritingPlan.class);
    }

    private ToolRegistry.Definition requireDraftTool(String tool) {
        var definition = registry.require(tool);
        if (!DraftTools.START_ARTICLE_DRAFT.equals(definition.name())) {
            throw new IllegalArgumentException("工具授权与当前操作不一致");
        }
        return definition;
    }

    public record DraftProposal(String approvalId, String tool, String title, Integer sessionId, WritingPlan plan,
                                Integer draftVersion, String instruction, Integer candidateVersionNo, Integer planVersion,
                                com.putl.agentservice.enums.DraftEditMode editMode,
                                List<com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact> facts,
                                com.putl.agentservice.model.dto.RepairDraftRequest repair, ReviewDraftRequest review, String markdown,
                                WorkspaceToolActions.ArticleTarget article, PreciseDraftEdit preciseEdit) {
        public DraftProposal(String approvalId, String tool, String title, Integer sessionId, WritingPlan plan) {
            this(approvalId, tool, title, sessionId, plan, null, null, null, null, null, null, null, null, null, null, null);
        }
    }

    public record AuthorizedDraftRun(Integer sessionId, String approvalId) {
    }

    public record ToolResult(String content, DraftDetailDTO draft) {
    }

    public record ApprovedDraftMaterial(WritingPlan plan, int sourcePlanVersion) {
    }
}
