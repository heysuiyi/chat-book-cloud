package com.putl.agentservice.tool;

import com.putl.agentservice.draft.DraftRevisionService;
import com.putl.agentservice.draft.ProjectArticleCandidate;
import com.putl.agentservice.draft.ProjectCandidateConfirmation;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.dto.UpdateWritingPlanRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;

import java.util.List;
import java.util.Objects;

import static com.putl.agentservice.tool.ToolRegistry.*;

@Component
public class WorkspaceToolActions {

    private final WritingPlanService plans;
    private final ArticleClient articles;
    private final DraftRevisionService drafts;
    private final ProjectCandidateConfirmation projects;
    private final ToolApprovalService approvals;

    public WorkspaceToolActions(WritingPlanService plans, ArticleClient articles,
                                DraftRevisionService drafts, ProjectCandidateConfirmation projects, ToolApprovalService approvals) {
        this.plans = plans;
        this.articles = articles;
        this.drafts = drafts;
        this.projects = projects;
        this.approvals = approvals;
    }

    public Arguments bind(String userId, Integer sessionId, DraftToolCall call) {
        var session = plans.requireOwnedSession(sessionId, userId);
        var notebook = plans.snapshot(session);
        if (READ_WRITING_PLAN.equals(call.name())) {
            if (notebook.plan() == null) throw new IllegalArgumentException("当前会话尚无写作计划");
            return new Arguments(notebook.planVersion(), null, null, null, null, null, null, null, null, null);
        }
        if (SAVE_WRITING_PLAN.equals(call.name())) {
            if (notebook.mode() != NotebookMode.CHAT || session.getTargetDraftId() != null
                    || call.plan() == null || call.plan().goal().isBlank() || call.plan().outline().isEmpty()) {
                throw new IllegalArgumentException("请提供写作目标及大纲，且计划须可编辑");
            }
            return new Arguments(notebook.planVersion(), null, null, call.plan(), null, null, null, null, null, null);
        }
        var draft = requireDraft(sessionId, userId);
        String instruction = call.instruction() == null ? "" : call.instruction().strip();
        if ((REVISE_DRAFT.equals(call.name()) || PROJECT_REVISION.equals(call.name()))
                && (!StringUtils.hasText(instruction) || instruction.length() > 4000)) {
            throw new IllegalArgumentException("请提供具体的修改要求");
        }
        DraftEditMode mode = REVISE_DRAFT.equals(call.name())
                ? call.editMode() == null ? DraftEditMode.REWRITE : DraftEditMode.valueOf(call.editMode()) : null;
        if (ADOPT_DRAFT.equals(call.name()) && (call.candidateVersionNo() == null || call.candidateVersionNo() <= 0)) {
            throw new IllegalArgumentException("请指定要采用的候选版本");
        }
        List<Fact> facts = ANNOTATE_FACTS.equals(call.name()) ? call.facts() : null;
        if (ANNOTATE_FACTS.equals(call.name()) && (facts == null || facts.isEmpty())) {
            throw new IllegalArgumentException("请提供用于标注的事实目录");
        }
        RepairDraftRequest repair = REPAIR_FINDING.equals(call.name()) ? bindRepair(call, userId, sessionId, draft) : null;
        ReviewDraftRequest review = REVIEW_DRAFT.equals(call.name()) ? new ReviewDraftRequest(
                sessionId, draft.getDraftId(), draft.getCurrentVersionNo(),
                call.evidence() == null ? List.of() : call.evidence(), Boolean.TRUE.equals(call.archiveForBook())) : null;
        return new Arguments(notebook.planVersion(), draft.getDraftId(), draft.getCurrentVersionNo(),
                PROJECT_REVISION.equals(call.name()) ? notebook.plan() : null, instruction, mode,
                call.candidateVersionNo(), facts, repair, review);
    }

    private RepairDraftRequest bindRepair(DraftToolCall call, String userId, Integer sessionId, DraftDetailDTO draft) {
        var review = approvals.read(userId, sessionId, call.reviewResultId());
        if (!REVIEW_DRAFT.equals(review.tool()) || review.status() != ToolApprovalService.Status.COMPLETED
                || review.result() == null || !StringUtils.hasText(call.replacement())) {
            throw new IllegalArgumentException("请指定已完成的审稿结果和替换文字");
        }
        var report = JsonUtil.getObjectMapper().convertValue(review.result().get("modelResult"), DraftReviewReport.class);
        Integer index = call.findingIndex();
        if (report == null || !Objects.equals(report.draftId(), draft.getDraftId())
                || !Objects.equals(report.baseVersionNo(), draft.getCurrentVersionNo())
                || report.findings() == null || index == null || index < 0 || index >= report.findings().size()) {
            throw new IllegalArgumentException("审稿结果或修复位置与当前稿件不符");
        }
        var originalRequest = JsonUtil.getObjectMapper().convertValue(review.arguments(), Arguments.class).review();
        return new RepairDraftRequest(sessionId, draft.getDraftId(), draft.getCurrentVersionNo(),
                report.findings().get(index), call.replacement().strip(), originalRequest.evidence(), report.evidenceFingerprint());
    }

    public Result execute(String tool, String userId, Integer sessionId, Arguments args, List<ProjectFile> files) {
        if (READ_WRITING_PLAN.equals(tool) || SAVE_WRITING_PLAN.equals(tool)) {
            var session = plans.requireOwnedSession(sessionId, userId);
            var notebook = plans.snapshot(session);
            if (notebook.planVersion() != args.planVersion()) {
                throw new IllegalArgumentException("写作计划已变化，请重新发起操作");
            }
            var result = READ_WRITING_PLAN.equals(tool) ? notebook
                    : plans.save(new UpdateWritingPlanRequest(sessionId, args.planVersion(), args.plan()), userId);
            return new Result(result, null);
        }
        var draft = requireDraft(sessionId, userId);
        if (!Objects.equals(draft.getDraftId(), args.draftId())
                || !Objects.equals(draft.getCurrentVersionNo(), args.draftVersion())) {
            throw new IllegalArgumentException("草稿版本已变化，请重新发起操作");
        }
        return switch (tool) {
            case OPEN_DRAFT_EDITOR -> new Result("已取得当前稿件 v" + args.draftVersion() + "，可在编辑器中打开。", draft);
            case REVIEW_DRAFT -> new Result(drafts.reviewDraft(args.review()), null);
            case REVISE_DRAFT -> new Result(revise(sessionId, args), null);
            case PROJECT_REVISION -> new Result(project(sessionId, args, files), null);
            case ADOPT_DRAFT -> new Result(adopt(sessionId, args), null);
            case ANNOTATE_FACTS -> new Result(drafts.proposeFacts(
                    new ProposeDraftFactsRequest(sessionId, args.draftId(), args.draftVersion(), args.facts())), null);
            case REPAIR_FINDING -> new Result(drafts.repairDraft(args.repair()), null);
            default -> throw new IllegalArgumentException("此工具当前不可用");
        };
    }

    private Object revise(Integer sessionId, Arguments args) {
        var request = new OptimizeDraftRequest();
        request.setSessionId(sessionId);
        request.setDraftId(args.draftId());
        request.setBaseVersionNo(args.draftVersion());
        request.setEditMode(args.editMode());
        request.setInstruction(args.instruction());
        return drafts.optimizeDraft(request);
    }

    private Object project(Integer sessionId, Arguments args, List<ProjectFile> files) {
        if (files == null || files.isEmpty()) {
            throw new IllegalArgumentException("请先选择本次允许读取的项目资料");
        }
        var current = args.plan();
        var plan = current == null ? new WritingPlan(args.instruction(), "", null, null, null, null)
                : new WritingPlan(args.instruction(), current.audience(), current.outline(), current.materials(),
                        current.styleRules(), current.openQuestions());
        var request = new ProjectArticleCandidate.Request(String.valueOf(sessionId), files, plan);
        var prepared = projects.prepare(new ProjectCandidateConfirmation.PrepareRequest(
                sessionId, args.draftId(), args.draftVersion(), request));
        if (prepared.confirmationId() == null) {
            return prepared.preview();
        }
        var saved = projects.confirm(new ProjectCandidateConfirmation.ConfirmRequest(sessionId, prepared.confirmationId()));
        return new ProjectOutcome(saved, prepared.preview().review(), prepared.preview().candidate());
    }

    private Object adopt(Integer sessionId, Arguments args) {
        var request = new AdoptDraftVersionRequest();
        request.setSessionId(sessionId);
        request.setDraftId(args.draftId());
        request.setBaseVersionNo(args.draftVersion());
        request.setVersionNo(args.candidateVersionNo());
        drafts.adoptVersion(request);
        return "已采用草稿 v" + args.candidateVersionNo() + "。";
    }

    public DraftDetailDTO requireDraft(Integer sessionId, String userId) {
        var session = plans.requireOwnedSession(sessionId, userId);
        Integer draftId = session.getTargetDraftId();
        if (draftId == null) throw new IllegalArgumentException("当前会话尚未关联草稿");
        var result = articles.getDraftDetail(draftId);
        var draft = result == null || !result.isSuccess() ? null : result.getData();
        if (draft == null || !Objects.equals(draftId, draft.getDraftId())
                || !Objects.equals(session.getUserId(), draft.getUserId()) || draft.getCurrentVersionNo() == null) {
            throw new IllegalArgumentException("当前稿件无法读取或没有访问权限");
        }
        return draft;
    }

    public record Arguments(int planVersion, Integer draftId, Integer draftVersion, WritingPlan plan,
                            String instruction, DraftEditMode editMode, Integer candidateVersionNo,
                            List<Fact> facts, RepairDraftRequest repair, ReviewDraftRequest review) {
    }

    public record Result(Object modelResult, DraftDetailDTO editorDraft) {
    }

    public record ProjectOutcome(ProjectCandidateConfirmation.Confirmation version,
                                 Object review, Object candidate) {
    }
}
