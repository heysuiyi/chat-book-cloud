package com.putl.agentservice.tool;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.draft.DraftRevisionService;
import com.putl.agentservice.draft.ProjectArticleCandidate;
import com.putl.agentservice.draft.ProjectCandidateConfirmation;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.DraftRepairResponse;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.tool.WorkspaceToolActions.Result;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 当前草稿的读取、改稿和审查工具。 */
@Component
@RequiredArgsConstructor
public class DraftTools {

    private final DraftRevisionService drafts;
    private final ProjectCandidateConfirmation projects;
    private final ToolApprovalService approvals;
    private final PlanTools planTools;
    private final ToolReceipts receipts;

    ApprovalArguments bind(WritingTool tool, String userId, int sessionId, DraftToolCall call,
                   DraftDetailDTO draft, int planVersion) {
        var args = ApprovalArguments.forDraft(planVersion, draft);
        String instruction = Objects.toString(call.instruction(), "").strip();
        args.instruction(instruction);
        switch (tool) {
            case READ_DRAFT -> { }
            case REVISE_DRAFT, PROJECT_REVISION -> {
                if (instruction.isEmpty() || instruction.length() > 4000) {
                    throw new IllegalArgumentException("请提供具体的修改要求");
                }
                if (tool == WritingTool.PROJECT_REVISION) args.plan(planTools.planForWriting(sessionId, userId));
                else args.editMode(call.editMode() == null ? DraftEditMode.REWRITE : DraftEditMode.valueOf(call.editMode()));
            }
            case ANNOTATE_FACTS -> {
                if (call.facts() == null || call.facts().isEmpty()) throw new IllegalArgumentException("请提供用于标注的事实目录");
                args.facts(List.copyOf(call.facts()));
            }
            case REPAIR_FINDING -> args.repair(bindRepair(call, userId, sessionId, draft));
            case REVIEW_DRAFT -> args.review(new ReviewDraftRequest(sessionId, draft.getDraftId(), draft.getCurrentVersionNo(),
                    call.evidence() == null ? List.of() : call.evidence(), Boolean.TRUE.equals(call.archiveForBook())));
            case PRECISE_EDIT_DRAFT -> {
                var edit = new PreciseDraftEdit(call.originalText(), call.replacement());
                edit.applyTo(draft.getContent());
                args.preciseEdit(edit);
            }
            default -> throw new IllegalArgumentException("此草稿工具当前不可用");
        }
        return args.build();
    }

    Result execute(WritingTool tool, Integer sessionId, DraftDetailDTO draft, ApprovalArguments args, List<ProjectFile> files,
                   String approvalId, StreamingControl control) {
        return switch (tool) {
            case READ_DRAFT -> new Result(draft, null);
            case REVIEW_DRAFT -> new Result(drafts.reviewDraft(args.review(), approvalId), null);
            case REVISE_DRAFT -> new Result(revise(sessionId, args), null);
            case PRECISE_EDIT_DRAFT -> new Result(preciseEdit(sessionId, args, approvalId), null);
            case PROJECT_REVISION -> new Result(project(sessionId, args, args.projectFiles() == null ? files : args.projectFiles()), null);
            case ANNOTATE_FACTS -> new Result(drafts.proposeFacts(
                    new ProposeDraftFactsRequest(sessionId, args.draftId(), args.draftVersion(), args.facts())), null);
            case REPAIR_FINDING -> new Result(repair(sessionId, args, approvalId, control), null);
            default -> throw new IllegalArgumentException("此草稿工具当前不可用");
        };
    }

    private RepairDraftRequest bindRepair(DraftToolCall call, String userId, Integer sessionId, DraftDetailDTO draft) {
        if (!StringUtils.hasText(call.reviewResultId()) || !StringUtils.hasText(call.replacement())) {
            throw new IllegalArgumentException("请指定已完成的审稿结果和替换文字");
        }
        var review = reviewResult(userId, sessionId, call.reviewResultId());
        var report = review.report();
        Integer index = call.findingIndex();
        if (report == null || !Objects.equals(report.draftId(), draft.getDraftId())
                || !Objects.equals(report.baseVersionNo(), draft.getCurrentVersionNo())
                || report.findings() == null || index == null || index < 0 || index >= report.findings().size()) {
            throw new IllegalArgumentException("审稿结果或修复位置与当前稿件不符");
        }
        return new RepairDraftRequest(sessionId, draft.getDraftId(), draft.getCurrentVersionNo(),
                report.findings().get(index), call.replacement().strip(), review.request().evidence(), report.evidenceFingerprint());
    }

    private ToolReceipts.Review reviewResult(String user, int session, String id) {
        if (id.startsWith("run-")) return receipts.review(user, session, id.substring(4));
        var review = approvals.read(user, session, id);
        if (!WritingTool.REVIEW_DRAFT.matches(review.tool()) || review.status() != ToolApprovalService.Status.COMPLETED
                || review.result() == null) throw new IllegalArgumentException("请指定已完成的审稿结果和替换文字");
        var mapper = JsonUtil.getObjectMapper();
        return new ToolReceipts.Review(mapper.convertValue(review.arguments(), ApprovalArguments.class).review(),
                mapper.convertValue(review.result().get("modelResult"), DraftReviewReport.class));
    }

    private Object revise(Integer sessionId, ApprovalArguments args) {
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

    private Object preciseEdit(Integer sessionId, ApprovalArguments args, String approvalId) {
        var response = drafts.preciseEdit(sessionId, args.draftId(), args.draftVersion(), args.preciseEdit(), approvalId);
        adoptVersion(sessionId, args, response.getCandidateVersionNo());
        return response;
    }

    private Object project(Integer sessionId, ApprovalArguments args, List<ProjectFile> files) {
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
            // 回执会留在审批记录里并交给聊天模型。未成稿时不转交项目原文或内部取证轨迹。
            var status = prepared.preview().collection().status();
            String reason = switch (status) {
                case INSUFFICIENT -> "所选资料不足以支持改稿，请补充相关原文。";
                case REPEATED_REQUEST -> "重复请求了相同的资料，请明确需要参考的文件或段落。";
                case BUDGET_EXHAUSTED -> "已达到本次取证上限，请缩小资料范围后重试。";
                case COMPLETE -> throw new IllegalStateException("未取得项目候选确认凭据");
            };
            return Map.of("collection", Map.of("status", status), "saved", false, "reason", reason);
        }
        var saved = projects.confirm(new ProjectCandidateConfirmation.ConfirmRequest(sessionId, prepared.confirmationId()));
        adoptVersion(sessionId, args, saved.candidateVersionNo());
        return new ProjectOutcome(saved, prepared.preview().review(), prepared.preview().candidate());
    }

    private Object repair(Integer sessionId, ApprovalArguments args, String approvalId, StreamingControl control) {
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

    private void adoptVersion(Integer sessionId, ApprovalArguments args, Integer version) {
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
