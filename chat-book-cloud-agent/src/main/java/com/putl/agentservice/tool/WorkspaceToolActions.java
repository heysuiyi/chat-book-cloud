package com.putl.agentservice.tool;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.draft.DraftDetailRead;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingResources.DraftState;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.agentservice.workspace.WritingTool.Resource;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand.Action;
import lombok.RequiredArgsConstructor;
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
@RequiredArgsConstructor
public class WorkspaceToolActions {

    private final WritingPlanService plans;
    private final ArticleClient articles;
    private final PlanTools planTools;
    private final DraftTools draftTools;
    private final ArticleTools articleTools;

    ApprovalArguments bind(String userId, Integer sessionId, DraftToolCall call, LongConsumer elapsedNanos) {
        var operation = WritingTool.require(call.name());
        var resource = operation.resource();
        if (resource == Resource.PLAN_DOCUMENT) {
            return planTools.bind(operation, userId, sessionId, call);
        }
        var session = plans.requireOwnedSession(sessionId, userId);
        var draft = requireDraft(session, elapsedNanos);
        operation.requireAvailable(WritingResources.forDraft(draft, false));
        var notebook = plans.snapshot(session);
        if (resource == Resource.DRAFT) {
            return draftTools.bind(operation, userId, sessionId, call, draft, notebook.planVersion());
        }
        return ApprovalArguments.forDraft(notebook.planVersion(), draft).build();
    }

    Result execute(String tool, String userId, Integer sessionId, ApprovalArguments args, List<ProjectFile> files,
                          String approvalId) {
        return execute(tool, userId, sessionId, args, files, approvalId, StreamingControl.noop());
    }

    Result execute(String tool, String userId, Integer sessionId, ApprovalArguments args, List<ProjectFile> files,
                   String approvalId, StreamingControl control) {
        var operation = WritingTool.require(tool);
        var resource = operation.resource();
        if (resource == Resource.PLAN_DOCUMENT) {
            return planTools.execute(operation, userId, sessionId, args, approvalId);
        }

        if (operation == WritingTool.DELETE_DRAFT) {
            return articleTools.execute(deletionCommand(userId, sessionId, args, approvalId));
        }

        var draft = requireBoundDraft(tool, userId, sessionId, args);
        var resources = WritingResources.forDraft(draft, false);
        if (resource == Resource.ARTICLE
                && (!operation.isAvailable(resources) || !Objects.equals(draft.getCurrentVersionNo(), args.draftVersion()))) {
            return articleTools.recoverStatus(operation, draft, args.draftVersion(), approvalId);
        }
        operation.requireAvailable(resources);
        if (!Objects.equals(draft.getCurrentVersionNo(), args.draftVersion())) {
            if (operation == WritingTool.PRECISE_EDIT_DRAFT) {
                return recoverPreciseEdit(draft, args.draftVersion(), approvalId);
            }
            if (operation == WritingTool.REPAIR_FINDING) {
                return new Result(draftTools.recoverRepair(draft, args.draftVersion(), approvalId), null);
            }
            throw new IllegalArgumentException("草稿版本已变化，请重新发起操作");
        }

        return switch (resource) {
            case DRAFT -> draftTools.execute(operation, sessionId, draft, args, files, approvalId, control);
            case EDITOR -> new Result("已取得当前稿件 v" + draft.getCurrentVersionNo() + "，可在画布中打开文章。", draft);
            case ARTICLE -> articleTools.execute(operation, draft, approvalId);
            case PLAN_DOCUMENT -> throw new IllegalStateException("计划文档应由计划工具执行");
        };
    }

    Result recoverReceipt(String tool, String userId, Integer sessionId, ApprovalArguments args, String approvalId) {
        var operation = WritingTool.require(tool);
        return switch (operation) {
            // 只读操作可重放，送审由 Article 用同一审批号去重。
            case READ_DRAFT, READ_WRITING_PLAN, PUBLISH_DRAFT ->
                    execute(tool, userId, sessionId, args, null, approvalId);
            case SAVE_WRITING_PLAN, UPDATE_WRITING_PLAN ->
                    planTools.saveApprovedPlan(userId, sessionId, args, approvalId);
            case DELETE_DRAFT -> articleTools.recoverStatus(deletionCommand(userId, sessionId, args, approvalId));
            case UNPUBLISH_ARTICLE -> articleTools.recoverStatus(operation,
                    requireBoundDraft(tool, userId, sessionId, args), args.draftVersion(), approvalId);
            case REVIEW_DRAFT, REPAIR_FINDING, PRECISE_EDIT_DRAFT -> {
                var draft = requireBoundDraft(tool, userId, sessionId, args);
                operation.requireAvailable(WritingResources.forDraft(draft, false));
                if (operation == WritingTool.REVIEW_DRAFT) {
                    yield new Result(draftTools.recoverArchivedReview(draft, args.draftVersion(), approvalId), null);
                }
                if (operation == WritingTool.REPAIR_FINDING) {
                    yield new Result(draftTools.resumeRepairAdoption(draft, args.draftVersion(), approvalId), null);
                }
                yield recoverPreciseEdit(draft, args.draftVersion(), approvalId);
            }
            default -> throw new IllegalArgumentException("该工具不支持核对执行回执");
        };
    }

    private WorkspaceArticleCommand deletionCommand(String userId, Integer sessionId, ApprovalArguments args, String approvalId) {
        var session = plans.requireOwnedSession(sessionId, userId);
        if (args.article() == null || args.article().articleId() == null || args.draftId() == null
                || !Objects.equals(args.draftId(), session.getTargetDraftId())
                || (session.getTargetArticleId() != null && !session.getTargetArticleId().equals(args.article().articleId()))) {
            throw new IllegalArgumentException("删除授权与当前会话稿件不一致");
        }
        // 草稿删除后详情不可读。操作和回执均使用已确认的身份，由 Article 核对。
        return new WorkspaceArticleCommand(args.article().articleId(), args.draftId(), session.getUserId(),
                args.draftVersion(), Action.DELETE_DRAFT, approvalId);
    }

    private DraftDetailDTO requireBoundDraft(String tool, String userId, Integer sessionId, ApprovalArguments args) {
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
            boolean hasArticle = session.getTargetArticleId() != null;
            var state = hasArticle ? DraftState.UNAVAILABLE : DraftState.UNBOUND;
            return new DraftPreflight(new WritingResources(hasPlan, state, hasArticle), null, false);
        }
        // 只复用本轮工具回执中与当前会话绑定一致的可读稿件。
        if (DraftDetailRead.readable(session, toolResultDraft)) {
            return new DraftPreflight(WritingResources.forDraft(toolResultDraft, hasPlan), toolResultDraft, true);
        }
        try {
            var draft = requireDraft(session, elapsedNanos);
            var resources = WritingResources.forDraft(draft, hasPlan);
            return new DraftPreflight(resources, resources.canReadDraft() ? draft : null, false);
        } catch (IllegalArgumentException unavailable) {
            // 无法读取已绑定的稿件时继续保留绑定，防止重复创建首稿。
            return new DraftPreflight(new WritingResources(hasPlan, DraftState.UNAVAILABLE, false), null, false);
        }
    }

    /** 已授权的预检数据仅交给本轮聊天；审批仍须独立读取。 */
    public record DraftPreflight(WritingResources resources, DraftDetailDTO draft, boolean reusedToolResultDraft) {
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
        if (!DraftDetailRead.boundTo(session, draft)) {
            throw new IllegalArgumentException("当前稿件无法读取或没有访问权限");
        }
        return draft;
    }

    public PlanDocumentService.Document currentPlan(Integer sessionId, String userId) {
        return planTools.currentDocument(sessionId, userId);
    }

    public record Result(Object modelResult, DraftDetailDTO editorDraft) {
    }
}
