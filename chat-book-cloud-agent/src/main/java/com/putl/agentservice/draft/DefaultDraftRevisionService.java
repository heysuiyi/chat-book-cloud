package com.putl.agentservice.draft;

import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.ExtractSummaryRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.DraftFactProposalReport;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;
import com.putl.agentservice.model.vo.DraftRepairResponse;
import com.putl.agentservice.model.vo.DraftRepairResponse.Change;
import com.putl.agentservice.model.vo.DraftRepairResponse.Verification;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.DraftReviewReport.Finding;
import com.putl.agentservice.model.vo.DraftReviewReport.ReviewFocus;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.agentservice.runtime.WritingAgentRuntime;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.DraftRepairRunResult;
import com.putl.articleservice.api.dto.ResumeDraftRepairRequest;
import com.putl.articleservice.api.dto.DraftVersionAdoptRequest;
import com.putl.articleservice.api.dto.FinishDraftRepairRequest;
import com.putl.articleservice.api.dto.StartDraftRepairRequest;
import com.putl.articleservice.api.dto.SaveDraftReviewRequest;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class DefaultDraftRevisionService implements DraftRevisionService {

    private final WritingAgentRuntime runtime;
    private final ModelTaskGateway modelTaskGateway;
    private final WritingPlanService writingPlans;
    private final ArticleClient articleClient;
    private final DraftEvidenceReview evidenceReview;
    private final DraftFactProposals factProposals;

    public DefaultDraftRevisionService(WritingAgentRuntime runtime, ModelTaskGateway modelTaskGateway,
                                        WritingPlanService writingPlans, ArticleClient articleClient,
                                        DraftEvidenceReview evidenceReview, DraftFactProposals factProposals) {
        this.runtime = runtime;
        this.modelTaskGateway = modelTaskGateway;
        this.writingPlans = writingPlans;
        this.articleClient = articleClient;
        this.evidenceReview = evidenceReview;
        this.factProposals = factProposals;
    }

    @Override
    public DraftOptimizeResponse optimizeDraft(OptimizeDraftRequest request) {
        if (request == null || request.getBaseVersionNo() == null || request.getBaseVersionNo() <= 0
                || request.getEditMode() == null || !StringUtils.hasText(request.getInstruction())) {
            throw new IllegalArgumentException("请指定草稿基准版本、修改方式和修改要求");
        }
        DraftDetailDTO draft = requireBaseDraft(request.getSessionId(), request.getDraftId(), request.getBaseVersionNo());

        ArticleDraftResult candidate = runtime.editDraft(draft, request.getInstruction().strip(), request.getEditMode());
        CreateDraftVersionRequest versionRequest = candidateRequest(draft, candidate, request.getInstruction().strip());
        CreateDraftResponse saved = saveCandidate(versionRequest);
        return DraftOptimizeResponse.builder()
                .draftId(saved.getDraftId())
                .baseVersionNo(versionRequest.getBaseVersionNo())
                .candidateVersionNo(saved.getVersionNo())
                .editMode(request.getEditMode())
                .title(candidate.getTitle())
                .summary(versionRequest.getSummary())
                .content(candidate.getContent())
                .build();
    }

    @Override
    public DraftOptimizeResponse preciseEdit(Integer sessionId, Integer draftId, Integer baseVersionNo, PreciseDraftEdit edit,
                                           String approvalId) {
        if (!StringUtils.hasText(approvalId)) {
            throw new IllegalArgumentException("精确改稿缺少工具审批 ID");
        }
        DraftDetailDTO draft = requireBaseDraft(sessionId, draftId, baseVersionNo);
        var candidate = new ArticleDraftResult();
        candidate.setTitle(draft.getTitle());
        candidate.setSummary(draft.getSummary());
        candidate.setContent(edit.applyTo(draft.getContent()));
        var versionRequest = candidateRequest(draft, candidate, "精确修改");
        // 与 Redis 审批键使用同一个 UUID 表示，候选保存后可按审批重放原版号。
        versionRequest.setConfirmationId(UUID.fromString(approvalId).toString());
        versionRequest.setUserId(draft.getUserId());
        var saved = saveCandidate(versionRequest);
        return DraftOptimizeResponse.builder()
                .draftId(saved.getDraftId())
                .baseVersionNo(baseVersionNo)
                .candidateVersionNo(saved.getVersionNo())
                .title(candidate.getTitle())
                .summary(candidate.getSummary())
                .content(candidate.getContent())
                .build();
    }

    @Override
    public DraftReviewReport reviewDraft(ReviewDraftRequest request) {
        return reviewDraft(request, null);
    }

    @Override
    public DraftReviewReport reviewDraft(ReviewDraftRequest request, String approvalId) {
        if (request == null || request.baseVersionNo() == null || request.baseVersionNo() <= 0) {
            throw new IllegalArgumentException("请指定审稿基准版本");
        }
        DraftDetailDTO draft = requireBaseDraft(request.sessionId(), request.draftId(), request.baseVersionNo());
        if (Boolean.TRUE.equals(request.archiveForBook()) && approvalId != null) {
            var archived = findArchivedReview(draft.getDraftId(), draft.getUserId(), draft.getCurrentVersionNo(), approvalId);
            if (archived != null) return archived;
        }
        DraftReviewReport report = evidenceReview.review(draft, request.evidence());
        if (!Boolean.TRUE.equals(request.archiveForBook())
                || (!report.findings().isEmpty()
                && report.findings().stream().noneMatch(finding -> finding.status() == SupportStatus.SUPPORTED))) {
            requireBaseDraft(request.sessionId(), request.draftId(), request.baseVersionNo());
            return report;
        }
        String input = JsonUtil.toJsonString(new ReviewArchiveInput(report.evidenceFingerprint(),
                request.evidence() == null ? List.of() : request.evidence()));
        var saved = articleClient.saveDraftReview(new SaveDraftReviewRequest(draft.getDraftId(), draft.getCurrentVersionNo(),
                draft.getUserId(), input, JsonUtil.toJsonString(report), approvalId));
        if (saved == null || !saved.isSuccess() || !StringUtils.hasText(saved.getData())) {
            throw new IllegalStateException(errorMessage(saved, "无法保存审稿依据"));
        }
        return attachReviewId(report, saved.getData());
    }

    @Override
    public DraftReviewReport recoverArchivedReview(Integer draftId, Integer userId, Integer versionNo, String approvalId) {
        var report = findArchivedReview(draftId, userId, versionNo, approvalId);
        if (report == null) {
            throw new IllegalArgumentException("未找到该审批对应的当前审稿归档");
        }
        return report;
    }

    private DraftReviewReport findArchivedReview(Integer draftId, Integer userId, Integer versionNo, String approvalId) {
        var result = articleClient.findApprovedDraftReview(draftId, userId, versionNo, UUID.fromString(approvalId).toString());
        if (result == null || !result.isSuccess()) {
            throw new IllegalStateException(errorMessage(result, "无法核对审稿归档结果"));
        }
        var archived = result.getData();
        return archived == null ? null : attachReviewId(
                JsonUtil.parseObject(archived.reportJson(), DraftReviewReport.class), archived.reviewId());
    }

    private DraftReviewReport attachReviewId(DraftReviewReport report, String reviewId) {
        return new DraftReviewReport(report.draftId(), report.baseVersionNo(), report.ruleVersion(),
                report.evidenceFingerprint(), report.findings(), reviewId);
    }

    private record ReviewArchiveInput(String evidenceFingerprint, List<ReviewDraftRequest.Evidence> evidence) {
    }

    @Override
    public DraftFactProposalReport proposeFacts(ProposeDraftFactsRequest request) {
        if (request == null || request.baseVersionNo() == null || request.baseVersionNo() <= 0) {
            throw new IllegalArgumentException("请指定事实标注的草稿基准版本");
        }
        var draft = requireBaseDraft(request.sessionId(), request.draftId(), request.baseVersionNo());
        var report = factProposals.propose(draft, request.catalogue());
        requireBaseDraft(request.sessionId(), request.draftId(), request.baseVersionNo());
        return report;
    }

    @Override
    public DraftRepairResponse repairDraft(RepairDraftRequest request) {
        return repairDraft(request, StreamingControl.noop());
    }

    @Override
    public DraftRepairResponse repairDraft(RepairDraftRequest request, StreamingControl control) {
        control.throwIfCancelled();
        StreamingControl.throwIfInterrupted();
        if (request == null || request.baseVersionNo() == null || request.baseVersionNo() <= 0
                || !StringUtils.hasText(request.evidenceFingerprint()) || !StringUtils.hasText(request.replacement())) {
            throw new IllegalArgumentException("请提供基准版本、审稿资料指纹和替换文本");
        }
        Finding target = request.target();
        if (target == null || (target.status() != SupportStatus.MISSING && target.status() != SupportStatus.INSUFFICIENT)
                || !StringUtils.hasText(target.explanation()) || !StringUtils.hasText(target.claim())) {
            throw new IllegalArgumentException("请指定审稿报告中待修复的断言");
        }
        String replacement = request.replacement();
        if (replacement.equals(target.claim())) {
            throw new IllegalArgumentException("替换文本须修改原句");
        }
        DraftDetailDTO draft = requireWritingDraft(request.sessionId(), request.draftId());
        String inputJson = JsonUtil.toJsonString(new RepairDraftRequest(request.sessionId(), request.draftId(),
                request.baseVersionNo(), target, replacement, request.evidence(), request.evidenceFingerprint()));
        String operationId = operationId(request.operationId(), inputJson);
        control.throwIfCancelled();
        StreamingControl.throwIfInterrupted();
        var started = requireRepairResult(articleClient.startDraftRepair(new StartDraftRepairRequest(draft.getDraftId(),
                request.baseVersionNo(), operationId, inputJson)), "无法开始或恢复修复运行");
        if (started.resultJson() != null) {
            return completedRepair(started);
        }
        requireBaseVersion(draft, request.baseVersionNo());

        String original = draft.getContent();
        int start = target.startOffset();
        int end = target.endOffset();
        if (original == null || start < 0 || end <= start || end > original.length()
                || !original.substring(start, end).equals(target.claim())) {
            throw new IllegalArgumentException("修复位置与基准草稿原句不符，请重新审稿");
        }
        String content = original.substring(0, start) + replacement + original.substring(end);
        Change change = new Change(start, end, start + replacement.length(), target.claim(), replacement);
        ReviewFocus focus = new ReviewFocus(start, target.claim(), target.explanation(), replacement);
        control.throwIfCancelled();
        StreamingControl.throwIfInterrupted();
        DraftReviewReport report = evidenceReview.recheck(draft, content, request.evidence(),
                request.evidenceFingerprint(), focus, control);
        Verification status = verification(report, change);
        CreateDraftVersionRequest candidate = null;
        if (status == Verification.VERIFIED) {
            var revisedDraft = new ArticleDraftResult(draft.getTitle(), draft.getSummary(), content);
            candidate = candidateRequest(draft, revisedDraft, "定点修复审稿断言");
        }
        var preview = new DraftRepairResponse(operationId, draft.getDraftId(), draft.getCurrentVersionNo(), null,
                content, change, status, report);
        control.throwIfCancelled();
        StreamingControl.throwIfInterrupted();
        var finished = requireRepairResult(articleClient.finishDraftRepair(new FinishDraftRepairRequest(draft.getDraftId(),
                operationId, JsonUtil.toJsonString(preview), candidate)), "无法提交修复运行结果");
        return completedRepair(finished);
    }

    @Override
    public DraftRepairResponse recoverCompletedRepair(Integer draftId, Integer userId, Integer baseVersionNo, String approvalId) {
        return requireCompletedRepair(articleClient.findCompletedDraftRepair(
                draftId, userId, baseVersionNo, UUID.fromString(approvalId).toString()));
    }

    @Override
    public DraftRepairResponse resumeRepairAdoption(Integer draftId, Integer userId, Integer baseVersionNo, String approvalId) {
        StreamingControl.throwIfInterrupted();
        return requireCompletedRepair(articleClient.resumeDraftRepairAdoption(new ResumeDraftRepairRequest(
                draftId, userId, baseVersionNo, UUID.fromString(approvalId).toString())));
    }

    private DraftRepairResponse requireCompletedRepair(CommonResult<DraftRepairRunResult> result) {
        if (result == null || !result.isSuccess()) {
            throw new IllegalStateException("暂时无法核对定点修复结果，请重试");
        }
        if (result.getData() == null) {
            throw new IllegalArgumentException("暂未确认定点修复已完成，或候选已不是当前版本");
        }
        return completedRepair(result.getData());
    }

    private String operationId(String suppliedId, String inputJson) {
        if (suppliedId == null) {
            return UUID.nameUUIDFromBytes(inputJson.getBytes(StandardCharsets.UTF_8)).toString();
        }
        UUID parsed = UUID.fromString(suppliedId);
        if (!parsed.toString().equalsIgnoreCase(suppliedId)) {
            throw new IllegalArgumentException("修复操作 ID 须为标准 UUID");
        }
        return parsed.toString();
    }

    private DraftRepairRunResult requireRepairResult(CommonResult<DraftRepairRunResult> result, String fallback) {
        if (result == null || !result.isSuccess() || result.getData() == null) {
            throw new IllegalStateException(errorMessage(result, fallback));
        }
        return result.getData();
    }

    private DraftRepairResponse completedRepair(DraftRepairRunResult result) {
        DraftRepairResponse preview = JsonUtil.parseObject(result.resultJson(), DraftRepairResponse.class);
        if (preview == null) {
            throw new IllegalStateException("修复运行缺少已提交的结果");
        }
        return new DraftRepairResponse(preview.operationId(), preview.draftId(), preview.baseVersionNo(),
                result.candidateVersionNo(), preview.content(), preview.change(), preview.status(), preview.review());
    }

    private Verification verification(DraftReviewReport report, Change change) {
        boolean targetChecked = report.findings().stream()
                .anyMatch(finding -> finding.startOffset() == change.startOffset()
                        && finding.endOffset() == change.revisedEndOffset() && finding.claim().equals(change.after()));
        if (!targetChecked) {
            return Verification.TARGET_NOT_CHECKED;
        }
        return report.findings().stream().allMatch(finding -> finding.status() == SupportStatus.SUPPORTED)
                ? Verification.VERIFIED : Verification.UNRESOLVED;
    }

    private CreateDraftVersionRequest candidateRequest(DraftDetailDTO draft, ArticleDraftResult candidate, String instruction) {
        CreateDraftVersionRequest request = new CreateDraftVersionRequest();
        request.setDraftId(draft.getDraftId());
        request.setBaseVersionNo(draft.getCurrentVersionNo());
        request.setTitle(candidate.getTitle());
        request.setSummary(Objects.toString(candidate.getSummary(), Objects.toString(draft.getSummary(), "")));
        request.setContent(candidate.getContent());
        request.setSourceType("OPTIMIZE");
        request.setInstruction(instruction);
        return request;
    }

    private CreateDraftResponse saveCandidate(CreateDraftVersionRequest request) {
        CommonResult<CreateDraftResponse> result = articleClient.createDraftVersion(request);
        if (result == null || !result.isSuccess() || result.getData() == null
                || result.getData().getVersionNo() == null) {
            throw new IllegalStateException(errorMessage(result, "候选草稿未保存，请刷新当前草稿后重试"));
        }
        return result.getData();
    }

    @Override
    public ArticleSummaryResponse extractSummary(ExtractSummaryRequest request) {
        AiInvocationResult<ArticleSummaryResponse> summarized = modelTaskGateway.extractSummary(
                request == null ? null : request.getTitle(),
                request == null ? null : request.getContent());
        if (summarized == null || summarized.getData() == null) {
            return ArticleSummaryResponse.builder().summary("").build();
        }
        return summarized.getData();
    }

    @Override
    public void adoptVersion(AdoptDraftVersionRequest request) {
        if (request == null || request.getBaseVersionNo() == null || request.getBaseVersionNo() <= 0
                || request.getVersionNo() == null || request.getVersionNo() <= 0) {
            throw new IllegalArgumentException("请指定要采用的候选及其基准版本");
        }
        requireWritingDraft(request.getSessionId(), request.getDraftId());
        DraftVersionAdoptRequest adoptRequest = new DraftVersionAdoptRequest();
        adoptRequest.setDraftId(request.getDraftId());
        adoptRequest.setVersionNo(request.getVersionNo());
        adoptRequest.setBaseVersionNo(request.getBaseVersionNo());
        CommonResult<Void> result = articleClient.adoptDraftVersion(adoptRequest);
        if (result == null || !result.isSuccess()) {
            throw new IllegalStateException(errorMessage(result, "候选草稿未应用，请刷新当前草稿后重试"));
        }
    }

    private DraftDetailDTO requireBaseDraft(Integer sessionId, Integer draftId, Integer baseVersionNo) {
        DraftDetailDTO draft = requireWritingDraft(sessionId, draftId);
        requireBaseVersion(draft, baseVersionNo);
        return draft;
    }

    private void requireBaseVersion(DraftDetailDTO draft, Integer baseVersionNo) {
        if (!Objects.equals(draft.getCurrentVersionNo(), baseVersionNo)) {
            throw new IllegalArgumentException("草稿基准版本已变化，请刷新后重试");
        }
    }

    private DraftDetailDTO requireWritingDraft(Integer sessionId, Integer draftId) {
        AgentSessionDO session = writingPlans.requireOwnedSession(sessionId, UserContext.getUserId());
        if (writingPlans.snapshot(session).mode() != NotebookMode.WRITING
                || draftId == null || !Objects.equals(session.getTargetDraftId(), draftId)) {
            throw new IllegalArgumentException("请在写作状态下修改当前记事本关联的草稿");
        }
        CommonResult<DraftDetailDTO> result = articleClient.getDraftDetail(draftId);
        DraftDetailDTO draft = result == null || !result.isSuccess() ? null : result.getData();
        if (draft == null || !Objects.equals(draft.getUserId(), session.getUserId())
                || !Objects.equals(draftId, draft.getDraftId())) {
            throw new IllegalArgumentException("草稿不存在或无权限访问");
        }
        return draft;
    }

    private String errorMessage(CommonResult<?> result, String fallback) {
        return result != null && StringUtils.hasText(result.getMsg()) ? result.getMsg() : fallback;
    }
}
