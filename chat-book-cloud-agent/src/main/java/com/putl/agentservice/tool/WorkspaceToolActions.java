package com.putl.agentservice.tool;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.draft.DraftDetailRead;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.putl.agentservice.tool.ToolRegistry.DraftState;
import com.putl.agentservice.tool.ToolRegistry.Resource;
import com.putl.agentservice.tool.ToolRegistry.Resources;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand.Action;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

/** 解析会话资源，冻结审批目标，并把操作分派到所属资源。 */
@Slf4j
@Component
public class WorkspaceToolActions {

    private final ToolRegistry registry;
    private final WritingPlanService plans;
    private final ArticleClient articles;
    private final PlanTools planTools;
    private final DraftTools draftTools;
    private final EditorTools editorTools;
    private final ArticleTools articleTools;

    public WorkspaceToolActions(ToolRegistry registry, WritingPlanService plans, ArticleClient articles,
                                PlanTools planTools, DraftTools draftTools, EditorTools editorTools, ArticleTools articleTools) {
        this.registry = registry;
        this.plans = plans;
        this.articles = articles;
        this.planTools = planTools;
        this.draftTools = draftTools;
        this.editorTools = editorTools;
        this.articleTools = articleTools;
    }

    public Arguments bind(String userId, Integer sessionId, DraftToolCall call, LongConsumer elapsedNanos) {
        var resource = registry.resourceOf(call.name());
        if (resource == Resource.PLAN_DOCUMENT) {
            return planTools.bind(userId, sessionId, call);
        }
        var session = plans.requireOwnedSession(sessionId, userId);
        var draft = requireDraft(session, elapsedNanos);
        registry.requireAvailable(call.name(), Resources.forDraft(draft, false));
        var notebook = plans.snapshot(session);
        if (resource == Resource.DRAFT) {
            return draftTools.bind(userId, sessionId, call, draft, notebook);
        }
        return Arguments.forDraft(notebook.planVersion(), draft);
    }

    public Result execute(String tool, String userId, Integer sessionId, Arguments args, List<ProjectFile> files,
                          String approvalId) {
        return execute(tool, userId, sessionId, args, files, approvalId, StreamingControl.noop());
    }

    Result execute(String tool, String userId, Integer sessionId, Arguments args, List<ProjectFile> files,
                   String approvalId, StreamingControl control) {
        var resource = registry.resourceOf(tool);
        if (resource == Resource.PLAN_DOCUMENT) {
            return planTools.execute(tool, userId, sessionId, args, approvalId);
        }

        if (ArticleTools.DELETE_DRAFT.equals(tool)) {
            return articleTools.execute(deletionCommand(userId, sessionId, args, approvalId));
        }

        var draft = requireBoundDraft(tool, userId, sessionId, args);
        var resources = Resources.forDraft(draft, false);
        if (ArticleTools.supportsStatusReceipt(tool)
                && (!registry.isAvailable(tool, resources) || !Objects.equals(draft.getCurrentVersionNo(), args.draftVersion()))) {
            return articleTools.recoverStatus(tool, draft, args.draftVersion(), approvalId);
        }
        registry.requireAvailable(tool, resources);
        if (!Objects.equals(draft.getCurrentVersionNo(), args.draftVersion())) {
            if (DraftTools.PRECISE_EDIT_DRAFT.equals(tool)) {
                return recoverPreciseEdit(draft, args.draftVersion(), approvalId);
            }
            if (DraftTools.REPAIR_FINDING.equals(tool)) {
                return new Result(draftTools.recoverRepair(draft, args.draftVersion(), approvalId), null);
            }
            throw new IllegalArgumentException("草稿版本已变化，请重新发起操作");
        }

        return switch (resource) {
            case DRAFT -> draftTools.execute(tool, sessionId, draft, args, files, approvalId, control);
            case EDITOR -> editorTools.open(draft);
            case ARTICLE -> articleTools.execute(tool, draft, approvalId);
            case PLAN_DOCUMENT -> throw new IllegalStateException("计划文档应由计划工具执行");
        };
    }

    Result recoverReceipt(String tool, String userId, Integer sessionId, Arguments args, String approvalId) {
        // 送审事务用原审批去重。版本或状态变化时，执行路径只核对原回执。
        if (ToolApprovalService.canRepeatRead(tool) || ArticleTools.PUBLISH_DRAFT.equals(tool)) {
            return execute(tool, userId, sessionId, args, null, approvalId);
        }
        if (PlanTools.writesPlan(tool)) {
            return planTools.saveApprovedPlan(userId, sessionId, args, approvalId);
        }
        if (ArticleTools.DELETE_DRAFT.equals(tool)) {
            return articleTools.recoverStatus(deletionCommand(userId, sessionId, args, approvalId));
        }
        var draft = requireBoundDraft(tool, userId, sessionId, args);
        if (ArticleTools.supportsStatusReceipt(tool)) {
            return articleTools.recoverStatus(tool, draft, args.draftVersion(), approvalId);
        }
        registry.requireAvailable(tool, Resources.forDraft(draft, false));
        if (DraftTools.REVIEW_DRAFT.equals(tool)) {
            return new Result(draftTools.recoverArchivedReview(draft, args.draftVersion(), approvalId), null);
        }
        if (DraftTools.REPAIR_FINDING.equals(tool)) {
            return new Result(draftTools.resumeRepairAdoption(draft, args.draftVersion(), approvalId), null);
        }
        return recoverPreciseEdit(draft, args.draftVersion(), approvalId);
    }

    private WorkspaceArticleCommand deletionCommand(String userId, Integer sessionId, Arguments args, String approvalId) {
        var session = plans.requireOwnedSession(sessionId, userId);
        if (args.article() == null || args.article().articleId() == null || args.draftId() == null
                || !Objects.equals(args.draftId(), session.getTargetDraftId())) {
            throw new IllegalArgumentException("删除授权与当前会话稿件不一致");
        }
        // 草稿删除后详情不可读。操作和回执均使用已确认的身份，由 Article 核对。
        return new WorkspaceArticleCommand(args.article().articleId(), args.draftId(), session.getUserId(),
                args.draftVersion(), Action.DELETE_DRAFT, approvalId);
    }

    private DraftDetailDTO requireBoundDraft(String tool, String userId, Integer sessionId, Arguments args) {
        var draft = requireDraft(sessionId, userId, nanos -> log.info(
                "Article draft detail read for tool approval. tool={}, elapsedMs={}", tool, TimeUnit.NANOSECONDS.toMillis(nanos)));
        // 确认期间可能发生保存、下架或删除，恢复回执也要重新核对资源绑定。
        if (!Objects.equals(draft.getDraftId(), args.draftId())
                || (args.article() != null && !Objects.equals(args.article().articleId(), draft.getArticleId()))) {
            throw new IllegalArgumentException("草稿版本已变化，请重新发起操作");
        }
        return draft;
    }

    private Result recoverPreciseEdit(DraftDetailDTO draft, Integer baseVersionNo, String approvalId) {
        // 只有 Article 确认此审批的候选仍是当前版本，才从已读取的同版快照恢复回执。
        var match = articles.matchesCurrentConfirmation(draft.getDraftId(), draft.getUserId(), baseVersionNo,
                draft.getCurrentVersionNo(), UUID.fromString(approvalId).toString());
        if (match == null || !match.isSuccess()) {
            throw new IllegalStateException("暂时无法核对精确改稿的采用结果，请重试");
        }
        if (!Boolean.TRUE.equals(match.getData())) {
            throw new IllegalArgumentException("草稿版本已变化，请重新发起操作");
        }
        return new Result(DraftOptimizeResponse.builder()
                .draftId(draft.getDraftId()).baseVersionNo(baseVersionNo).candidateVersionNo(draft.getCurrentVersionNo())
                .title(draft.getTitle()).summary(draft.getSummary()).content(draft.getContent()).build(), null);
    }

    public DraftPreflight preflight(String userId, AgentSessionDO session, DraftDetailDTO toolResultDraft,
                                    LongConsumer elapsedNanos) {
        boolean hasPlan = planTools.hasPlan(session.getId(), userId);
        if (session.getTargetDraftId() == null) {
            return new DraftPreflight(new Resources(hasPlan, DraftState.UNBOUND, false), null, false);
        }
        // 只复用本轮工具回执中与当前会话绑定一致的可读稿件。
        if (matchesBoundDraft(session, toolResultDraft)
                && DraftState.fromArticleStatus(toolResultDraft.getStatus()).isReadable()) {
            return new DraftPreflight(Resources.forDraft(toolResultDraft, hasPlan), toolResultDraft, true);
        }
        try {
            var draft = requireDraft(session, elapsedNanos);
            var resources = Resources.forDraft(draft, hasPlan);
            return new DraftPreflight(resources, resources.canReadDraft() ? draft : null, false);
        } catch (IllegalArgumentException unavailable) {
            // 无法读取已绑定的稿件时继续保留绑定，防止重复创建首稿。
            return new DraftPreflight(new Resources(hasPlan, DraftState.UNAVAILABLE, false), null, false);
        }
    }

    /** 已授权的预检数据仅交给本轮聊天；审批仍须独立读取。 */
    public record DraftPreflight(Resources resources, DraftDetailDTO draft, boolean reusedToolResultDraft) {
    }

    public DraftDetailDTO requireDraft(Integer sessionId, String userId, LongConsumer elapsedNanos) {
        return requireDraft(plans.requireOwnedSession(sessionId, userId), elapsedNanos);
    }

    private DraftDetailDTO requireDraft(AgentSessionDO session, LongConsumer elapsedNanos) {
        Integer draftId = session.getTargetDraftId();
        if (draftId == null) {
            throw new IllegalArgumentException("当前会话尚未关联草稿");
        }
        var result = DraftDetailRead.fetch(articles, draftId, elapsedNanos);
        var draft = result == null || !result.isSuccess() ? null : result.getData();
        if (!matchesBoundDraft(session, draft)) {
            throw new IllegalArgumentException("当前稿件无法读取或没有访问权限");
        }
        return draft;
    }

    private boolean matchesBoundDraft(AgentSessionDO session, DraftDetailDTO draft) {
        return draft != null && Objects.equals(session.getTargetDraftId(), draft.getDraftId())
                && session.getUserId() != null && Objects.equals(session.getUserId(), draft.getUserId())
                && draft.getCurrentVersionNo() != null && draft.getCurrentVersionNo() > 0;
    }

    public PlanDocumentService.Document currentPlan(Integer sessionId, String userId) {
        return planTools.currentDocument(sessionId, userId);
    }

    // 保留 Redis 审批参数和前端回执的形状，拆分前生成的审批仍可解码。
    public record Arguments(int planVersion, Integer draftId, Integer draftVersion, WritingPlan plan,
                            String instruction, DraftEditMode editMode, Integer candidateVersionNo,
                            List<Fact> facts, RepairDraftRequest repair, ReviewDraftRequest review, String markdown,
                            ArticleTarget article, PreciseDraftEdit preciseEdit) {

        static Arguments forPlan(int version, String markdown) {
            return new Arguments(version, null, null, null, null, null, null, null, null, null, markdown, null, null);
        }

        static Arguments forDraft(int planVersion, DraftDetailDTO draft) {
            return new Arguments(planVersion, draft.getDraftId(), draft.getCurrentVersionNo(), null,
                    null, null, null, null, null, null, null, ArticleTarget.from(draft), null);
        }
    }

    public record ArticleTarget(Integer articleId, String title) {
        static ArticleTarget from(DraftDetailDTO draft) {
            return new ArticleTarget(draft.getArticleId(), draft.getTitle());
        }
    }

    public record Result(Object modelResult, DraftDetailDTO editorDraft) {
    }
}
