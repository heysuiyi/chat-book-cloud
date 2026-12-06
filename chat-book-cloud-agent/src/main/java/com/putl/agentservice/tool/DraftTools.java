package com.putl.agentservice.tool;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.draft.DraftRevisionService;
import com.putl.agentservice.draft.ProjectArticleCandidate;
import com.putl.agentservice.draft.ProjectCandidateConfirmation;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.DraftRepairResponse;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import com.putl.agentservice.tool.ToolRegistry.DraftState;
import com.putl.agentservice.tool.ToolRegistry.Resources;
import com.putl.agentservice.tool.WorkspaceToolActions.Arguments;
import com.putl.agentservice.tool.WorkspaceToolActions.ArticleTarget;
import com.putl.agentservice.tool.WorkspaceToolActions.Result;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand.Action;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.putl.agentservice.tool.ToolRegistry.Resource.DRAFT;
import static com.putl.agentservice.tool.ToolRegistry.register;

/** 当前草稿的读取、改稿、审查和删除工具。 */
@Component
public class DraftTools {

    public static final String START_ARTICLE_DRAFT = "start_article_draft";
    public static final String READ_DRAFT = "read_article_draft";
    public static final String REVIEW_DRAFT = "review_draft";
    public static final String REVISE_DRAFT = "revise_draft";
    public static final String PRECISE_EDIT_DRAFT = "precise_edit_draft";
    public static final String PROJECT_REVISION = "revise_with_project_files";
    public static final String ANNOTATE_FACTS = "annotate_draft_facts";
    public static final String REPAIR_FINDING = "repair_draft_finding";
    public static final String DELETE_DRAFT = "delete_article_draft";

    private final DraftRevisionService drafts;
    private final ProjectCandidateConfirmation projects;
    private final ToolApprovalService approvals;
    private final PlanTools planTools;
    private final ArticleTools articleTools;

    public DraftTools(DraftRevisionService drafts, ProjectCandidateConfirmation projects, ToolApprovalService approvals,
                      PlanTools planTools, ArticleTools articleTools) {
        this.drafts = drafts;
        this.projects = projects;
        this.approvals = approvals;
        this.planTools = planTools;
        this.articleTools = articleTools;
    }

    static List<ToolRegistry.Registration> registrations() {
        return List.of(
                register(DRAFT, START_ARTICLE_DRAFT, "生成文章草稿",
                        "根据当前会话的计划文档生成首稿。没有计划时，markdown 可提供完整的写作目标和素材。",
                        Resources::canCreateDraft),
                register(DRAFT, READ_DRAFT, "查看当前草稿", "读取当前会话关联稿件的正文及保存版本。", Resources::canReadDraft),
                register(DRAFT, REVIEW_DRAFT, "审稿", "审查当前稿件的事实依据。可提供 evidence 摘录"
                        + "（sourceId、version、locator、excerpt）。archiveForBook 用于归档书稿审查。", Resources::canEditDraft),
                register(DRAFT, REVISE_DRAFT, "修改草稿", "按 instruction 修改整篇当前稿件并保留历史版本。editMode 可选 POLISH 或 REWRITE。",
                        Resources::canEditDraft),
                register(DRAFT, PRECISE_EDIT_DRAFT, "精确修改", "仅当用户明确要求修改草稿中指定的句段时使用。选区或引用只提供上下文，"
                        + "解读、总结、评价或征求建议时直接回答。修改只替换一处可唯一定位的原文。先读取当前草稿，"
                        + "在 originalText 填入逐字匹配的原文，在 replacement 填入该处修改后的完整文本。其余正文保持原样。",
                        Resources::canEditDraft),
                register(DRAFT, PROJECT_REVISION, "使用项目资料改稿", "按 instruction 和作者本次选定的项目资料更新当前稿件。",
                        Resources::canEditDraft),
                register(DRAFT, ANNOTATE_FACTS, "提议事实标注", "按 facts 定位稿件中的数值陈述。每项包含 factId、scope、unit、description。",
                        Resources::canEditDraft),
                register(DRAFT, REPAIR_FINDING, "定点修复并复验", "按 reviewResultId、从零起算的 findingIndex 和 replacement 修复单处陈述。",
                        Resources::canEditDraft),
                register(DRAFT, DELETE_DRAFT, "删除草稿", "经作者两次确认后，删除当前未发布草稿。",
                        resources -> resources.hasArticle() && resources.draftState() == DraftState.DRAFT));
    }

    public static String previewPreciseEdit(DraftToolCall call, String selectedText) {
        if (call == null || !PRECISE_EDIT_DRAFT.equals(call.name())) {
            throw new IllegalArgumentException("这次没有收到精确修改工具的返回");
        }
        return new PreciseDraftEdit(call.originalText(), call.replacement()).replaceSelection(selectedText);
    }

    Arguments bind(String userId, Integer sessionId, DraftToolCall call, DraftDetailDTO draft, WritingNotebook notebook) {
        String instruction = call.instruction() == null ? "" : call.instruction().strip();
        if ((REVISE_DRAFT.equals(call.name()) || PROJECT_REVISION.equals(call.name()))
                && (!StringUtils.hasText(instruction) || instruction.length() > 4000)) {
            throw new IllegalArgumentException("请提供具体的修改要求");
        }
        DraftEditMode mode = REVISE_DRAFT.equals(call.name())
                ? call.editMode() == null ? DraftEditMode.REWRITE : DraftEditMode.valueOf(call.editMode()) : null;
        List<Fact> facts = ANNOTATE_FACTS.equals(call.name()) ? call.facts() : null;
        if (ANNOTATE_FACTS.equals(call.name()) && (facts == null || facts.isEmpty())) {
            throw new IllegalArgumentException("请提供用于标注的事实目录");
        }
        RepairDraftRequest repair = REPAIR_FINDING.equals(call.name()) ? bindRepair(call, userId, sessionId, draft) : null;
        ReviewDraftRequest review = REVIEW_DRAFT.equals(call.name()) ? new ReviewDraftRequest(
                sessionId, draft.getDraftId(), draft.getCurrentVersionNo(),
                call.evidence() == null ? List.of() : call.evidence(), Boolean.TRUE.equals(call.archiveForBook())) : null;
        WritingPlan plan = PROJECT_REVISION.equals(call.name()) ? planTools.planForWriting(sessionId, userId) : null;
        PreciseDraftEdit preciseEdit = null;
        if (PRECISE_EDIT_DRAFT.equals(call.name())) {
            preciseEdit = new PreciseDraftEdit(call.originalText(), call.replacement());
            preciseEdit.applyTo(draft.getContent());
        }
        return new Arguments(notebook.planVersion(), draft.getDraftId(), draft.getCurrentVersionNo(), plan,
                instruction, mode, null, facts, repair, review, null, ArticleTarget.from(draft), preciseEdit);
    }

    Result execute(String tool, Integer sessionId, DraftDetailDTO draft, Arguments args, List<ProjectFile> files,
                   String approvalId, StreamingControl control) {
        return switch (tool) {
            case READ_DRAFT -> new Result(draft, null);
            case REVIEW_DRAFT -> new Result(drafts.reviewDraft(args.review(), approvalId), null);
            case REVISE_DRAFT -> new Result(revise(sessionId, args), null);
            case PRECISE_EDIT_DRAFT -> new Result(preciseEdit(sessionId, args, approvalId), null);
            case PROJECT_REVISION -> new Result(project(sessionId, args, files), null);
            case ANNOTATE_FACTS -> new Result(drafts.proposeFacts(
                    new ProposeDraftFactsRequest(sessionId, args.draftId(), args.draftVersion(), args.facts())), null);
            case REPAIR_FINDING -> new Result(repair(sessionId, args, approvalId, control), null);
            case DELETE_DRAFT -> articleTools.changeStatus(draft, Action.DELETE_DRAFT);
            default -> throw new IllegalArgumentException("此草稿工具当前不可用");
        };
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

    private Object preciseEdit(Integer sessionId, Arguments args, String approvalId) {
        var response = drafts.preciseEdit(sessionId, args.draftId(), args.draftVersion(), args.preciseEdit(), approvalId);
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

    private Object repair(Integer sessionId, Arguments args, String approvalId, StreamingControl control) {
        var request = args.repair();
        // 审批 ID 关联本次复验结果，区分内容相同的不同审批。
        var operationId = UUID.fromString(approvalId).toString();
        var response = drafts.repairDraft(new RepairDraftRequest(request.sessionId(), request.draftId(),
                request.baseVersionNo(), request.target(), request.replacement(), request.evidence(),
                request.evidenceFingerprint(), operationId), control);
        if (response.candidateVersionNo() != null) {
            control.throwIfCancelled();
            StreamingControl.throwIfInterrupted();
            adoptVersion(sessionId, args, response.candidateVersionNo());
        }
        return response;
    }

    DraftRepairResponse recoverRepair(DraftDetailDTO draft, Integer baseVersionNo, String approvalId) {
        return drafts.recoverCompletedRepair(draft.getDraftId(), draft.getUserId(), baseVersionNo, approvalId);
    }

    DraftReviewReport recoverArchivedReview(DraftDetailDTO draft, Integer baseVersionNo, String approvalId) {
        return drafts.recoverArchivedReview(draft.getDraftId(), draft.getUserId(), baseVersionNo, approvalId);
    }

    DraftRepairResponse resumeRepairAdoption(DraftDetailDTO draft, Integer baseVersionNo, String approvalId) {
        return drafts.resumeRepairAdoption(draft.getDraftId(), draft.getUserId(), baseVersionNo, approvalId);
    }

    private void adoptVersion(Integer sessionId, Arguments args, Integer version) {
        var request = new AdoptDraftVersionRequest();
        request.setSessionId(sessionId);
        request.setDraftId(args.draftId());
        request.setBaseVersionNo(args.draftVersion());
        request.setVersionNo(version);
        drafts.adoptVersion(request);
    }

    public record ProjectOutcome(ProjectCandidateConfirmation.Confirmation version, Object review, Object candidate) {
    }
}
