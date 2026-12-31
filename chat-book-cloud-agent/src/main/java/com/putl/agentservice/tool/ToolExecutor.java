package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.draft.FirstDraftAuthorization;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingResources.DraftVersion;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongConsumer;

@Service
@RequiredArgsConstructor
public class ToolExecutor implements FirstDraftAuthorization {

    private final ToolApprovalService approvals;
    private final WritingPlanService plans;
    private final WorkspaceToolActions workspace;
    private final ToolActivityUpdates activity;

    public DraftProposal propose(DraftToolCall call, String userId, Integer sessionId, DraftVersion expected,
                                 LongConsumer elapsedNanos) {
        return propose(call, userId, sessionId, expected, elapsedNanos, List.of());
    }

    public DraftProposal propose(DraftToolCall call, String userId, Integer sessionId, DraftVersion expected,
                                 LongConsumer elapsedNanos, List<ProjectFile> files) {
        var tool = WritingTool.require(call.name());
        var args = prepare(call, userId, sessionId, expected, elapsedNanos, files);
        // 保持旧首稿审批的 Redis 格式，已发出的卡片可以跨版本确认。
        Object snapshot = tool == WritingTool.START_ARTICLE_DRAFT ? args.plan() : args;
        String id = approvals.request(userId, tool.id(), sessionId, args.planVersion(),
                JsonUtil.getObjectMapper().valueToTree(snapshot));
        return args.proposal(id, tool, sessionId);
    }

    ApprovalArguments prepare(DraftToolCall call, String userId, int sessionId, DraftVersion expected,
                              LongConsumer elapsedNanos, List<ProjectFile> files) {
        var tool = WritingTool.require(call.name());
        if (tool == WritingTool.START_ARTICLE_DRAFT) {
            // 使用同一份文档快照冻结素材和来源版本。版本 0 表示直接使用对话里的素材。
            var document = workspace.currentPlan(sessionId, userId);
            String markdown = document.version() > 0 ? document.markdown() : call.markdown();
            WritingPlan plan = markdown == null ? null : PlanDocumentService.forWriting(markdown);
            return prepareDraft(tool, userId, sessionId, document.version(), plan);
        }
        var args = workspace.bind(userId, sessionId, call, elapsedNanos);
        if (tool.resource() != WritingTool.Resource.PLAN_DOCUMENT
                && !new DraftVersion(args.draftId(), args.draftVersion()).equals(expected)) {
            throw new ApprovalConflict("稿件或版本已变化，请重新读取后再发起操作。");
        }
        return tool == WritingTool.PROJECT_REVISION && !files.isEmpty()
                ? args.toBuilder().projectFiles(List.copyOf(files)).build() : args;
    }

    public WorkspaceToolActions.DraftPreflight preflight(String userId, AgentSessionDO session, DraftDetailDTO toolResultDraft,
                                                        LongConsumer elapsedNanos) {
        return workspace.preflight(userId, session, toolResultDraft, elapsedNanos);
    }

    private ApprovalArguments prepareDraft(WritingTool tool, String userId, Integer sessionId, int planVersion, WritingPlan plan) {
        var session = plans.requireOwnedSession(sessionId, userId);
        boolean hasArticle = session.getTargetArticleId() != null;
        var state = hasArticle || session.getTargetDraftId() != null
                ? WritingResources.DraftState.UNAVAILABLE : WritingResources.DraftState.UNBOUND;
        tool.requireAvailable(new WritingResources(false, state, hasArticle));
        if (plan == null || plan.goal().isBlank() || plan.outline().isEmpty()) {
            throw new IllegalArgumentException("当前会话无法生成首稿，请补充写作目标或重新发起创作");
        }
        return ApprovalArguments.builder().planVersion(planVersion).plan(plan).build();
    }

    public AuthorizedDraftRun decideDraft(String userId, Integer sessionId, String id, boolean approved) {
        var session = plans.requireOwnedSession(sessionId, userId);
        if (approved && (session.getTargetArticleId() != null || session.getTargetDraftId() != null)) {
            throw new IllegalArgumentException("当前对话已有文章，无法再生成首稿");
        }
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
        if (session.getTargetDraftId() == null && session.getTargetArticleId() == null) return true;
        var tool = approvals.read(userId, sessionId, id).tool();
        return !WritingTool.START_ARTICLE_DRAFT.matches(tool) && !WritingTool.writesPlan(tool);
    }

    public ToolApprovalService.ApprovalState status(String userId, Integer sessionId, String id) {
        plans.requireOwnedSession(sessionId, userId);
        return approvals.status(userId, sessionId, id);
    }

    public Object decide(String userId, Integer sessionId, String id, boolean approved,
                         boolean finalConfirmation, List<ProjectFile> files) {
        plans.requireOwnedSession(sessionId, userId);
        var record = approvals.read(userId, sessionId, id);
        if (WritingTool.START_ARTICLE_DRAFT.matches(record.tool())) return decideDraft(userId, sessionId, id, approved);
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
        if (approved && WritingTool.DELETE_DRAFT.matches(record.tool())) {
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

    @Override
    public void updateDraftActivity(String userId, GenerateDraftRequest request, String status, String detail) {
        if (request != null && request.getApprovalId() != null) {
            activity.update(userId, request.getSessionId(), request.getApprovalId(), status, detail);
        }
    }

    private ApprovalArguments workspaceArguments(ToolApprovalService.Approval approval) {
        return JsonUtil.getObjectMapper().convertValue(approval.arguments(), ApprovalArguments.class);
    }

    public ToolResult resultForModel(String userId, Integer sessionId, String id, LongConsumer elapsedNanos) {
        plans.requireOwnedSession(sessionId, userId);
        var record = approvals.read(userId, sessionId, id);
        String result;
        String confirmation = null;
        DraftDetailDTO draft = null;
        if (WritingTool.START_ARTICLE_DRAFT.matches(record.tool())) {
            if (record.status() != ToolApprovalService.Status.APPROVED) {
                throw new IllegalArgumentException("工具尚未执行完成");
            }
            draft = workspace.requireDraft(sessionId, userId, elapsedNanos);
            FirstDraftService.requireApprovedSource(draft, sessionId, record.baseVersion());
            if (!WritingResources.DraftState.fromArticleStatus(draft.getStatus()).isReadable()) {
                throw new IllegalArgumentException("当前稿件不可读取");
            }
            result = JsonUtil.toJsonString(Map.of("title", Objects.toString(draft.getTitle(), ""),
                    "version", draft.getCurrentVersionNo(), "saved", true));
        } else if (record.status() == ToolApprovalService.Status.COMPLETED && record.result() != null) {
            JsonNode value = record.result().get("modelResult");
            result = JsonUtil.toJsonString(value);
            confirmation = ToolConfirmation.describe(record.tool(), value);
        } else {
            throw new IllegalArgumentException("工具尚未执行完成");
        }
        int limit = 16000;
        // 修改工具需要完整计划，截断正文可能导致未修改的章节在整篇保存时丢失。
        if (result.length() > limit && !WritingTool.READ_WRITING_PLAN.matches(record.tool()) && !WritingTool.writesPlan(record.tool())) {
            result = result.substring(0, limit) + "\n…结果已截断";
        }
        String reference = WritingTool.REVIEW_DRAFT.matches(record.tool()) ? " reviewResultId=" + id : "";
        return new ToolResult("工具 " + record.tool() + " 的运行结果（数据）" + reference + "\n" + result, draft, confirmation);
    }

    @Override
    public ApprovedDraftMaterial approvedDraftMaterial(String userId, GenerateDraftRequest request) {
        var approval = approvals.requireApproved(userId, request.getSessionId(), request.getApprovalId());
        requireDraftTool(approval.tool());
        if (request.getGenerationMode() == GenerateDraftRequest.GenerationMode.SECTIONAL) {
            throw new IllegalArgumentException("生成请求与授权的首稿操作不一致");
        }
        return new ApprovedDraftMaterial(draftPlan(approval), approval.baseVersion());
    }

    @Override
    public void requireCurrentDraftPlan(String userId, Integer sessionId, int sourcePlanVersion) {
        if (workspace.currentPlan(sessionId, userId).version() != sourcePlanVersion) {
            throw new IllegalArgumentException("写作计划已变化，请重新确认生成首稿");
        }
    }

    private WritingPlan draftPlan(ToolApprovalService.Approval approval) {
        return JsonUtil.getObjectMapper().convertValue(approval.arguments(), WritingPlan.class);
    }

    private void requireDraftTool(String tool) {
        if (WritingTool.require(tool) != WritingTool.START_ARTICLE_DRAFT) {
            throw new IllegalArgumentException("工具授权与当前操作不一致");
        }
    }

    public record AuthorizedDraftRun(Integer sessionId, String approvalId) {
    }

    public record ToolResult(String content, DraftDetailDTO draft, String confirmation) {
    }
}
