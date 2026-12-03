package com.putl.agentservice.draft;

import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.ExtractSummaryRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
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
import com.putl.articleservice.api.dto.DraftVersionAdoptRequest;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Objects;

@Service
public class DefaultDraftRevisionService implements DraftRevisionService {

    private final WritingAgentRuntime runtime;
    private final ModelTaskGateway modelTaskGateway;
    private final WritingPlanService writingPlans;
    private final ArticleClient articleClient;
    private final DraftEvidenceReview evidenceReview;

    public DefaultDraftRevisionService(WritingAgentRuntime runtime, ModelTaskGateway modelTaskGateway,
                                        WritingPlanService writingPlans, ArticleClient articleClient,
                                        DraftEvidenceReview evidenceReview) {
        this.runtime = runtime;
        this.modelTaskGateway = modelTaskGateway;
        this.writingPlans = writingPlans;
        this.articleClient = articleClient;
        this.evidenceReview = evidenceReview;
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
    public DraftReviewReport reviewDraft(ReviewDraftRequest request) {
        if (request == null || request.baseVersionNo() == null || request.baseVersionNo() <= 0) {
            throw new IllegalArgumentException("请指定审稿基准版本");
        }
        DraftDetailDTO draft = requireBaseDraft(request.sessionId(), request.draftId(), request.baseVersionNo());
        return evidenceReview.review(draft, request.evidence());
    }

    @Override
    public DraftRepairResponse repairDraft(RepairDraftRequest request) {
        if (request == null || request.baseVersionNo() == null || request.baseVersionNo() <= 0
                || !StringUtils.hasText(request.evidenceFingerprint()) || !StringUtils.hasText(request.replacement())) {
            throw new IllegalArgumentException("请提供基准版本、审稿资料指纹和替换文本");
        }
        DraftDetailDTO draft = requireBaseDraft(request.sessionId(), request.draftId(), request.baseVersionNo());
        Finding target = request.target();
        String original = draft.getContent();
        if (target == null || (target.status() != SupportStatus.MISSING && target.status() != SupportStatus.INSUFFICIENT)
                || !StringUtils.hasText(target.explanation()) || !StringUtils.hasText(target.claim())) {
            throw new IllegalArgumentException("请指定审稿报告中待修复的断言");
        }
        int start = target.startOffset();
        int end = target.endOffset();
        if (original == null || start < 0 || end <= start || end > original.length()
                || !original.substring(start, end).equals(target.claim())) {
            throw new IllegalArgumentException("修复位置与基准草稿原句不符，请重新审稿");
        }
        String replacement = request.replacement();
        if (replacement.equals(target.claim())) {
            throw new IllegalArgumentException("替换文本须修改原句");
        }

        String content = original.substring(0, start) + replacement + original.substring(end);
        Change change = new Change(start, end, start + replacement.length(), target.claim(), replacement);
        ReviewFocus focus = new ReviewFocus(start, target.claim(), target.explanation(), replacement);
        DraftReviewReport report = evidenceReview.recheck(draft, content, request.evidence(),
                request.evidenceFingerprint(), focus);
        Verification status = verification(report, change);
        Integer candidateVersion = null;
        if (status == Verification.VERIFIED) {
            var candidate = new ArticleDraftResult(draft.getTitle(), draft.getSummary(), content);
            candidateVersion = saveCandidate(candidateRequest(draft, candidate, "定点修复审稿断言")).getVersionNo();
        }
        return new DraftRepairResponse(draft.getDraftId(), draft.getCurrentVersionNo(), candidateVersion,
                content, change, status, report);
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
        if (!Objects.equals(draft.getCurrentVersionNo(), baseVersionNo)) {
            throw new IllegalArgumentException("草稿基准版本已变化，请刷新后重试");
        }
        return draft;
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
