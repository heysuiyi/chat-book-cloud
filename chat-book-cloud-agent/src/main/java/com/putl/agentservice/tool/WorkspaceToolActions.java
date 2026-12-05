package com.putl.agentservice.tool;

import com.putl.agentservice.draft.DraftRevisionService;
import com.putl.agentservice.draft.ProjectArticleCandidate;
import com.putl.agentservice.draft.ProjectCandidateConfirmation;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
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
    private final PlanDocumentService documents;

    public WorkspaceToolActions(WritingPlanService plans, ArticleClient articles,
                                DraftRevisionService drafts, ProjectCandidateConfirmation projects, ToolApprovalService approvals,
                                PlanDocumentService documents) {
        this.plans = plans;
        this.articles = articles;
        this.drafts = drafts;
        this.projects = projects;
        this.approvals = approvals;
        this.documents = documents;
    }

    public Arguments bind(String userId, Integer sessionId, DraftToolCall call) {
        var session = plans.requireOwnedSession(sessionId, userId);
        var notebook = plans.snapshot(session);
        if (LIST_DRAFTS.equals(call.name())) {
            return new Arguments(notebook.planVersion(), null, null, null, null, null, null, null, null, null, null, null);
        }
        if (READ_WRITING_PLAN.equals(call.name()) || SAVE_WRITING_PLAN.equals(call.name())) {
            var document = documents.current(sessionId, userId);
            String markdown = READ_WRITING_PLAN.equals(call.name()) ? document.markdown()
                    : call.markdown() == null && call.plan() != null ? PlanDocumentService.render(call.plan()) : call.markdown();
            if (markdown == null || markdown.isBlank() || markdown.length() > 64000) {
                throw new IllegalArgumentException("请提供有效的 Markdown 计划文档");
            }
            return new Arguments(document.version(), null, null, null, null, null, null, null, null, null, markdown, null);
        }
        var draft = requireDraft(sessionId, userId);
        requireStatus(call.name(), draft);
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
                call.candidateVersionNo(), facts, repair, review, null, new ArticleTarget(draft.getArticleId(), draft.getTitle()));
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
        if (LIST_DRAFTS.equals(tool)) return new Result(listArticles(sessionId, userId, false), null);
        if (READ_WRITING_PLAN.equals(tool) || SAVE_WRITING_PLAN.equals(tool)) {
            var current = documents.current(sessionId, userId);
            if (current.version() != args.planVersion()) {
                throw new IllegalArgumentException("写作计划已变化，请重新发起操作");
            }
            var result = READ_WRITING_PLAN.equals(tool) ? current
                    : documents.save(sessionId, userId, args.planVersion(), args.markdown());
            return new Result(result, null);
        }
        var draft = requireDraft(sessionId, userId);
        requireStatus(tool, draft);
        if (!Objects.equals(draft.getDraftId(), args.draftId())
                || !Objects.equals(draft.getCurrentVersionNo(), args.draftVersion())
                || (args.article() != null && !Objects.equals(args.article().articleId(), draft.getArticleId()))) {
            throw new IllegalArgumentException("草稿版本已变化，请重新发起操作");
        }
        return switch (tool) {
            case OPEN_DRAFT_EDITOR -> new Result("已取得当前稿件 v" + args.draftVersion() + "，可在编辑器中打开。", draft);
            case READ_DRAFT -> new Result(draft, null);
            case REVIEW_DRAFT -> new Result(drafts.reviewDraft(args.review()), null);
            case REVISE_DRAFT -> new Result(revise(sessionId, args), null);
            case PROJECT_REVISION -> new Result(project(sessionId, args, files), null);
            case ADOPT_DRAFT -> new Result(adopt(sessionId, args), null);
            case ANNOTATE_FACTS -> new Result(drafts.proposeFacts(
                    new ProposeDraftFactsRequest(sessionId, args.draftId(), args.draftVersion(), args.facts())), null);
            case REPAIR_FINDING -> new Result(repair(sessionId, args), null);
            case DELETE_DRAFT -> new Result(changeArticle(draft, WorkspaceArticleCommand.Action.DELETE_DRAFT), null);
            case PUBLISH_DRAFT -> new Result(changeArticle(draft, WorkspaceArticleCommand.Action.PUBLISH), null);
            case UNPUBLISH_ARTICLE -> new Result(changeArticle(draft, WorkspaceArticleCommand.Action.UNPUBLISH), null);
            case LIST_ARTICLES -> new Result(listArticles(sessionId, userId, true), null);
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
        var response = drafts.optimizeDraft(request);
        adoptVersion(sessionId, args, response.getCandidateVersionNo());
        return response;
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
        adoptVersion(sessionId, args, saved.candidateVersionNo());
        return new ProjectOutcome(saved, prepared.preview().review(), prepared.preview().candidate());
    }

    private Object adopt(Integer sessionId, Arguments args) {
        adoptVersion(sessionId, args, args.candidateVersionNo());
        return "当前稿件已更新为 v" + args.candidateVersionNo() + "。";
    }

    private Object repair(Integer sessionId, Arguments args) {
        var response = drafts.repairDraft(args.repair());
        if (response.candidateVersionNo() != null) adoptVersion(sessionId, args, response.candidateVersionNo());
        return response;
    }

    private void adoptVersion(Integer sessionId, Arguments args, Integer version) {
        var request = new AdoptDraftVersionRequest();
        request.setSessionId(sessionId);
        request.setDraftId(args.draftId());
        request.setBaseVersionNo(args.draftVersion());
        request.setVersionNo(version);
        drafts.adoptVersion(request);
    }

    private void requireStatus(String tool, DraftDetailDTO draft) {
        if ("UNPUBLISHED".equals(draft.getStatus()) && (PUBLISH_DRAFT.equals(tool) || LIST_ARTICLES.equals(tool))) return;
        String expected = UNPUBLISH_ARTICLE.equals(tool) || LIST_ARTICLES.equals(tool) ? "PUBLISHED" : "DRAFT";
        if (!expected.equals(draft.getStatus())) throw new IllegalArgumentException("当前文章状态不支持该操作");
    }

    private Object listArticles(Integer sessionId, String userId, boolean published) {
        var session = plans.requireOwnedSession(sessionId, userId);
        var result = articles.listWorkspaceArticles(session.getUserId(), published);
        if (result == null || !result.isSuccess()) {
            throw new IllegalArgumentException(result == null ? "文章服务暂不可用" : result.getMsg());
        }
        return result.getData();
    }

    private Object changeArticle(DraftDetailDTO draft, WorkspaceArticleCommand.Action action) {
        if (draft.getArticleId() == null) throw new IllegalArgumentException("草稿尚未关联文章");
        var result = articles.changeWorkspaceArticle(new WorkspaceArticleCommand(draft.getArticleId(), draft.getDraftId(),
                draft.getUserId(), draft.getCurrentVersionNo(), action));
        if (result == null || !result.isSuccess()) {
            throw new IllegalArgumentException(result == null ? "文章服务暂不可用" : result.getMsg());
        }
        return java.util.Map.of("articleId", draft.getArticleId(), "status", result.getData());
    }

    public String articleStatus(Integer sessionId, String userId) {
        try {
            return requireDraft(sessionId, userId).getStatus();
        } catch (RuntimeException unavailable) {
            return "UNAVAILABLE";
        }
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

    public PlanDocumentService.Document currentPlan(Integer sessionId, String userId) {
        return documents.current(sessionId, userId);
    }

    public record Arguments(int planVersion, Integer draftId, Integer draftVersion, WritingPlan plan,
                            String instruction, DraftEditMode editMode, Integer candidateVersionNo,
                            List<Fact> facts, RepairDraftRequest repair, ReviewDraftRequest review, String markdown,
                            ArticleTarget article) {
    }

    public record ArticleTarget(Integer articleId, String title) {
    }

    public record Result(Object modelResult, DraftDetailDTO editorDraft) {
    }

    public record ProjectOutcome(ProjectCandidateConfirmation.Confirmation version,
                                 Object review, Object candidate) {
    }
}
