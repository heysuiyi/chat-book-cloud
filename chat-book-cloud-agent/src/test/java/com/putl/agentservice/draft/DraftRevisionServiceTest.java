package com.putl.agentservice.draft;

import com.putl.agentservice.api.http.DraftWorkflowController;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Assessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.ClaimAssessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Quote;
import com.putl.agentservice.client.task.DraftFactProposalTask;
import com.putl.agentservice.client.task.DraftPolishTask;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftFactProposalReport.Reason;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;
import com.putl.agentservice.model.vo.DraftRepairResponse.Verification;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.DraftReviewReport.EvidenceReference;
import com.putl.agentservice.model.vo.DraftReviewReport.Finding;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.ArchivedDraftReview;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.DraftRepairRunResult;
import com.putl.articleservice.api.dto.FinishDraftRepairRequest;
import com.putl.articleservice.api.dto.SaveDraftReviewRequest;
import com.putl.articleservice.api.dto.StartDraftRepairRequest;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DraftRevisionServiceTest {

    private static final String ORIGINAL_CLAIM = "方案 A 将延迟降低 40%。";
    private static final String REPLACEMENT = "在固定负载下，方案 A 的 P95 延迟降低 40%。";
    private static final String SOURCE_QUOTE = "固定负载下 P95 延迟降低 40%。";
    private static final String PREFIX = "## 🧪 实验\n\n";
    private static final String SUFFIX = "\r\n\r\n**讨论**\r\n保留此段。";
    private static final Evidence BENCHMARK = new Evidence("benchmark", "v2", "第 4 页", SOURCE_QUOTE);

    private final ModelTaskExecutor tasks = mock(ModelTaskExecutor.class);
    private final DraftPolishTask polish = mock(DraftPolishTask.class);
    private final DraftRewriteLoop loop = mock(DraftRewriteLoop.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final DraftCandidates candidates = new DraftCandidates(tasks, polish, mock(ArticleSummaryTask.class), loop);
    private final ModelTaskExecutor reviewExecutor = mock(ModelTaskExecutor.class);
    private final DraftEvidenceReviewTask reviewTask = new DraftEvidenceReviewTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), new PromptTemplateLoader());
    private final DraftFactProposalTask factTask = new DraftFactProposalTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), new PromptTemplateLoader());
    private final DraftRevisionService service = new DraftRevisionService(candidates, plans, articles,
            new DraftEvidenceReview(reviewExecutor, reviewTask), new DraftFactProposals(reviewExecutor, factTask));
    private final ArticleDraftResult candidate = new ArticleDraftResult("新标题", "", "新正文");

    @BeforeEach
    void authorizeWritingSession() {
        AgentSessionDO session = AgentSessionDO.builder().id(11).userId(7).targetDraftId(24).build();
        when(plans.requireOwnedSession(eq(11), isNull())).thenReturn(session);
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(7).currentVersionNo(4).title("原标题").content("原稿正文").build()));
    }

    @Test
    void preciseEditPreservesAllContentOutsideItsUniqueTarget() {
        loadReviewDraft(PREFIX + ORIGINAL_CLAIM + SUFFIX);
        when(articles.createDraftVersion(any())).thenReturn(CommonResult.success(
                CreateDraftResponse.builder().draftId(24).versionNo(6).build()));
        var edit = new PreciseDraftEdit(ORIGINAL_CLAIM, REPLACEMENT);

        var approvalId = "0970b8ab-95b8-47a1-88d8-f18fb2314ccd";
        var result = service.preciseEdit(11, 24, 4, edit, approvalId);
        var replay = service.preciseEdit(11, 24, 4, edit, approvalId.substring(1));

        var written = ArgumentCaptor.forClass(CreateDraftVersionRequest.class);
        verify(articles, times(2)).createDraftVersion(written.capture());
        assertEquals(written.getAllValues().get(0), written.getAllValues().get(1));
        assertEquals(approvalId, written.getValue().getConfirmationId());
        assertEquals(7, written.getValue().getUserId());
        assertEquals(4, written.getValue().getBaseVersionNo());
        assertEquals(PREFIX + REPLACEMENT + SUFFIX, written.getValue().getContent());
        assertEquals(6, result.getCandidateVersionNo());
        assertEquals(6, replay.getCandidateVersionNo());
        assertThrows(IllegalArgumentException.class, () -> edit.applyTo(ORIGINAL_CLAIM + ORIGINAL_CLAIM));
        assertThrows(IllegalArgumentException.class, () -> service.preciseEdit(11, 24, 3, edit, approvalId));
        verifyNoInteractions(tasks, loop);
    }

    @Test
    void polishUsesOneModelRequestAndSavesAgainstTheLoadedVersion() {
        when(tasks.execute(eq(polish), any(DraftPolishTask.Input.class)))
                .thenReturn(new AiInvocationResult<>(candidate, 0, 0, 0, "test"));
        when(articles.createDraftVersion(any())).thenReturn(CommonResult.success(
                CreateDraftResponse.builder().draftId(24).versionNo(6).build()));

        DraftOptimizeResponse result = service.optimizeDraft(request(DraftEditMode.POLISH, 4));

        verify(tasks).execute(eq(polish), any(DraftPolishTask.Input.class));
        verifyNoInteractions(loop);
        ArgumentCaptor<CreateDraftVersionRequest> written = ArgumentCaptor.forClass(CreateDraftVersionRequest.class);
        verify(articles).createDraftVersion(written.capture());
        assertEquals(4, written.getValue().getBaseVersionNo());
        assertEquals(4, result.getBaseVersionNo());
        assertEquals(6, result.getCandidateVersionNo());
    }

    @Test
    void complexEditDelegatesToLoopAndDoesNotWriteWhenItFails() {
        when(loop.rewrite(any(), eq(4), eq("调整结构"))).thenThrow(new IllegalStateException("校验失败"));

        assertThrows(IllegalStateException.class, () -> service.optimizeDraft(request(DraftEditMode.REWRITE, 4)));

        verify(loop).rewrite(any(), eq(4), eq("调整结构"));
        verifyNoInteractions(tasks);
        verify(articles, never()).createDraftVersion(any());
    }

    @Test
    void staleRequestCannotRunTheModel() {
        assertThrows(IllegalArgumentException.class, () -> service.optimizeDraft(request(DraftEditMode.POLISH, 3)));
        verifyNoInteractions(tasks, loop);
    }

    @Test
    void propagatesArticleServiceRejectionWhenAdoptingCandidate() {
        AdoptDraftVersionRequest request = new AdoptDraftVersionRequest();
        request.setSessionId(11);
        request.setDraftId(24);
        request.setVersionNo(6);
        request.setBaseVersionNo(4);
        when(articles.adoptDraftVersion(any())).thenReturn(CommonResult.error(409, "草稿基准版本已变化"));

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> service.adoptVersion(request));

        assertEquals("草稿基准版本已变化", error.getMessage());
    }

    @Test
    void locatesOverstatedClaimAndReturnsVersionedVerbatimEvidence() throws Exception {
        String claim = "方案 A 将延迟降低 40%。";
        String content = "## 结果\n\n" + claim;
        String quote = "仅在固定负载下 P95 延迟降低 40%。";
        Evidence source = new Evidence("benchmark", "v2", "第 4 页", "🧪实验结果。" + quote);
        loadReviewDraft(content);
        when(reviewExecutor.execute(eq(reviewTask), any(), isNull(), any())).thenAnswer(call -> {
            var modelRequest = reviewTask.createRequest(call.getArgument(1));
            var input = JsonUtil.getObjectMapper().readTree(modelRequest.getMessages().get(0).getContent());
            assertEquals(content, input.path("content").asText());
            assertEquals("原标题", input.path("title").asText());
            assertEquals("原摘要", input.path("summary").asText());
            assertEquals(source.excerpt(), input.path("evidence").get(0).path("excerpt").asText());
            var assessment = reviewTask.parseResponse("""
                    {"findings":[{"claim":"方案 A 将延迟降低 40%。","status":"INSUFFICIENT",
                      "explanation":"原文只说明固定负载下的 P95。",
                      "evidence":[{"sourceId":"benchmark","quote":"仅在固定负载下 P95 延迟降低 40%。"}]}]}
                    """);
            return new AiInvocationResult<>(assessment, 0, 0, 0, "test");
        });

        DraftReviewReport report = service.reviewDraft(new ReviewDraftRequest(11, 24, 4, List.of(source)));

        assertEquals(24, report.draftId());
        assertEquals(4, report.baseVersionNo());
        assertEquals("evidence-support-v2", report.ruleVersion());
        var finding = report.findings().get(0);
        assertEquals(content.indexOf(claim), finding.startOffset());
        assertEquals(claim, content.substring(finding.startOffset(), finding.endOffset()));
        assertEquals(SupportStatus.INSUFFICIENT, finding.status());
        var reference = finding.evidence().get(0);
        assertEquals(7, reference.excerptStartOffset());
        assertEquals(quote, source.excerpt().substring(reference.excerptStartOffset(), reference.excerptEndOffset()));
        assertEquals("benchmark", reference.sourceId());
        assertEquals("v2", reference.version());
        assertEquals("第 4 页", reference.locator());
        verify(reviewExecutor).execute(eq(reviewTask), any(), isNull(), any());
        verify(articles, never()).createDraftVersion(any());
    }

    @Test
    void keepsRepeatedQuotesWithoutGuessingCoordinatesAndReadsOldEvidenceJson() {
        String claim = "原稿正文";
        String quote = "哈哈";
        var source = new Evidence("benchmark", "v2", "第 4 页", "哈哈哈");
        reviewReturns(new ClaimAssessment(claim, SupportStatus.SUPPORTED, "来源包含这句。",
                List.of(new Quote("benchmark", quote))));
        var report = service.reviewDraft(new ReviewDraftRequest(11, 24, 4, List.of(source)));
        var reference = report.findings().get(0).evidence().get(0);
        var legacyJson = """
                {"sourceId":"benchmark","version":"v2","locator":"第 4 页","quote":"哈哈"}
                """;

        assertEquals(JsonUtil.parseObject(legacyJson, EvidenceReference.class), reference);
        assertNull(reference.excerptStartOffset());
        assertNull(reference.excerptEndOffset());
        assertTrue(!JsonUtil.toJsonString(reference).contains("excerptStartOffset"));
    }

    @Test
    void reviewEndpointReturnsMissingEvidenceWithoutWritingAVersion() throws Exception {
        reviewReturns(new ClaimAssessment("原稿正文", SupportStatus.MISSING, "缺少相关来源。", List.of()));

        MockMvcBuilders.standaloneSetup(new DraftWorkflowController(service)).build()
                .perform(post("/agent/draft/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":11,\"draftId\":24,\"baseVersionNo\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.baseVersionNo").value(4))
                .andExpect(jsonPath("$.data.findings[0].status").value("MISSING"))
                .andExpect(jsonPath("$.data.findings[0].evidence").isEmpty());

        verify(articles, never()).createDraftVersion(any());
        verify(articles, never()).saveDraftReview(any());
    }

    @Test
    void archivesSupportedEvidenceForTheCurrentVersionWhenRequested() throws Exception {
        loadReviewDraft(REPLACEMENT);
        reviewReturns(supportedReplacement());
        when(articles.saveDraftReview(any())).thenReturn(CommonResult.success("archive-24"));
        var report = service.reviewDraft(new ReviewDraftRequest(11, 24, 4, List.of(BENCHMARK), true));

        var saved = ArgumentCaptor.forClass(SaveDraftReviewRequest.class);
        verify(articles).saveDraftReview(saved.capture());
        assertEquals(4, saved.getValue().versionNo());
        assertEquals(7, saved.getValue().userId());
        assertEquals("archive-24", report.archiveId());
        var archived = JsonUtil.getObjectMapper().readTree(saved.getValue().reportJson())
                .path("findings").get(0).path("evidence").get(0);
        assertEquals(report.findings().get(0).evidence().get(0).excerptStartOffset(),
                archived.path("excerptStartOffset").intValue());
        verify(articles, never()).createDraftVersion(any());
    }

    @Test
    void approvedArchiveReplaysTheStoredReportWithoutAnotherModelCall() {
        loadReviewDraft(REPLACEMENT);
        reviewReturns(supportedReplacement());
        String approvalId = "ff60c0eb-6728-4ba5-8988-78955ce67655";
        var request = new ReviewDraftRequest(11, 24, 4, List.of(BENCHMARK), true);
        when(articles.findApprovedDraftReview(24, 7, 4, approvalId))
                .thenReturn(CommonResult.<ArchivedDraftReview>success(null));
        when(articles.saveDraftReview(any())).thenReturn(CommonResult.success("archive-24"));
        var report = service.reviewDraft(request, approvalId);
        var saved = ArgumentCaptor.forClass(SaveDraftReviewRequest.class);
        verify(articles).saveDraftReview(saved.capture());
        assertEquals(approvalId, saved.getValue().approvalId());
        when(articles.findApprovedDraftReview(24, 7, 4, approvalId)).thenReturn(CommonResult.success(
                new ArchivedDraftReview("archive-24", saved.getValue().reportJson())));
        clearInvocations(reviewExecutor);

        assertEquals(report, service.recoverArchivedReview(24, 7, 4, approvalId));
        assertEquals(report, service.reviewDraft(request, approvalId));
        verifyNoInteractions(reviewExecutor);
        verify(articles).saveDraftReview(any());
    }

    @Test
    void archivesAnExplicitReviewWithNoClaims() throws Exception {
        loadReviewDraft("先来看看消费机制。");
        reviewReturns();
        when(articles.saveDraftReview(any())).thenReturn(CommonResult.success("archive-24"));
        var report = service.reviewDraft(new ReviewDraftRequest(11, 24, 4, null, true));

        var saved = ArgumentCaptor.forClass(SaveDraftReviewRequest.class);
        verify(articles).saveDraftReview(saved.capture());
        assertTrue(JsonUtil.getObjectMapper().readTree(saved.getValue().inputJson()).path("evidence").isEmpty());
        assertTrue(report.findings().isEmpty());
        assertEquals("archive-24", report.archiveId());
    }

    @Test
    void rejectsStaleOrUnlinkedDraftBeforeEvidenceReview() {
        assertThrows(IllegalArgumentException.class, () -> service.reviewDraft(new ReviewDraftRequest(11, 24, 3, null)));
        assertThrows(IllegalArgumentException.class, () -> service.reviewDraft(new ReviewDraftRequest(11, 25, 4, null)));
        verifyNoInteractions(reviewExecutor);
        verify(articles, never()).getDraftDetail(25);
    }

    @Test
    void rejectsFabricatedEvidenceAndUnlocatableClaims() {
        var request = new ReviewDraftRequest(11, 24, 4,
                List.of(new Evidence("benchmark", "v2", "第 4 页", "来源原文。")));
        reviewReturns(new ClaimAssessment("原稿正文", SupportStatus.SUPPORTED, "模型给出的理由。",
                List.of(new Quote("benchmark", "来源中没有这句。"))));
        assertThrows(IllegalStateException.class, () -> service.reviewDraft(request));

        reviewReturns(new ClaimAssessment("稿件中没有这句。", SupportStatus.MISSING, "缺少来源。", List.of()));
        assertThrows(IllegalStateException.class, () -> service.reviewDraft(request));
    }

    @Test
    void repairEndpointSavesOnlyTheSelectedChangeAfterRecheckingTheCandidate() throws Exception {
        RepairDraftRequest request = planRepair(SUFFIX);
        String repairedContent = PREFIX + REPLACEMENT + SUFFIX;
        when(reviewExecutor.execute(eq(reviewTask), any(), isNull(), any())).thenAnswer(call -> {
            var modelRequest = reviewTask.createRequest(call.getArgument(1));
            var input = JsonUtil.getObjectMapper().readTree(modelRequest.getMessages().get(0).getContent());
            assertEquals(repairedContent, input.path("content").asText());
            assertEquals(ORIGINAL_CLAIM, input.path("focus").path("originalClaim").asText());
            assertEquals(REPLACEMENT, input.path("focus").path("revisedClaim").asText());
            assertEquals("v2", input.path("evidence").get(0).path("version").asText());
            return new AiInvocationResult<>(new Assessment(List.of(supportedReplacement())), 0, 0, 0, "test");
        });

        MockMvcBuilders.standaloneSetup(new DraftWorkflowController(service)).build()
                .perform(post("/agent/draft/review/repair").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtil.toJsonString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operationId").isString())
                .andExpect(jsonPath("$.data.status").value("VERIFIED"))
                .andExpect(jsonPath("$.data.candidateVersionNo").value(7))
                .andExpect(jsonPath("$.data.change.startOffset").value(PREFIX.length()))
                .andExpect(jsonPath("$.data.change.originalEndOffset").value(PREFIX.length() + ORIGINAL_CLAIM.length()))
                .andExpect(jsonPath("$.data.change.revisedEndOffset").value(PREFIX.length() + REPLACEMENT.length()))
                .andExpect(jsonPath("$.data.change.before").value(ORIGINAL_CLAIM))
                .andExpect(jsonPath("$.data.change.after").value(REPLACEMENT));

        var saved = ArgumentCaptor.forClass(FinishDraftRepairRequest.class);
        verify(articles).finishDraftRepair(saved.capture());
        assertEquals(4, saved.getValue().candidate().getBaseVersionNo());
        assertEquals(repairedContent, saved.getValue().candidate().getContent());
        assertEquals("原标题", saved.getValue().candidate().getTitle());
        assertEquals("原摘要", saved.getValue().candidate().getSummary());
        verify(articles, never()).adoptDraftVersion(any());
    }

    @Test
    void unresolvedRelatedClaimPreventsCandidateCreationWithoutLosingThePreview() {
        String relatedClaim = "因此在任意负载下延迟都可降低 40%。";
        RepairDraftRequest request = planRepair("\n\n" + relatedClaim);
        reviewReturns(supportedReplacement(), new ClaimAssessment(relatedClaim, SupportStatus.INSUFFICIENT,
                "不能从固定负载结果推及任意负载。", List.of(new Quote("benchmark", SOURCE_QUOTE))));

        var preview = service.repairDraft(request);

        assertEquals(Verification.UNRESOLVED, preview.status());
        assertNull(preview.candidateVersionNo());
        assertEquals(PREFIX + REPLACEMENT + "\n\n" + relatedClaim, preview.content());
        assertEquals(relatedClaim, preview.review().findings().get(1).claim());
        var saved = ArgumentCaptor.forClass(FinishDraftRepairRequest.class);
        verify(articles).finishDraftRepair(saved.capture());
        assertNull(saved.getValue().candidate());
    }

    @Test
    void reportWithoutTheExactRepairedClaimCannotApproveTheCandidate() {
        RepairDraftRequest request = planRepair(SUFFIX);
        reviewReturns();

        var preview = service.repairDraft(request);

        assertEquals(Verification.TARGET_NOT_CHECKED, preview.status());
        assertNull(preview.candidateVersionNo());
        var saved = ArgumentCaptor.forClass(FinishDraftRepairRequest.class);
        verify(articles).finishDraftRepair(saved.capture());
        assertNull(saved.getValue().candidate());
    }

    @Test
    void rejectsStaleVersionWrongAnchorAndChangedEvidenceBeforeRechecking() {
        RepairDraftRequest request = planRepair(SUFFIX);
        clearInvocations(reviewExecutor);
        var target = request.target();
        var wrongAnchor = new Finding(target.startOffset() - 1, target.endOffset() - 1,
                target.claim(), target.status(), target.explanation(), target.evidence());
        Evidence changed = new Evidence("benchmark", "v2", "第 4 页", SOURCE_QUOTE + "补充内容。");

        assertThrows(IllegalArgumentException.class, () -> service.repairDraft(new RepairDraftRequest(11, 24, 3,
                target, REPLACEMENT, request.evidence(), request.evidenceFingerprint())));
        assertThrows(IllegalArgumentException.class, () -> service.repairDraft(new RepairDraftRequest(11, 24, 4,
                wrongAnchor, REPLACEMENT, request.evidence(), request.evidenceFingerprint())));
        assertThrows(IllegalArgumentException.class, () -> service.repairDraft(new RepairDraftRequest(11, 24, 4,
                target, REPLACEMENT, List.of(changed), request.evidenceFingerprint())));

        verifyNoInteractions(reviewExecutor);
        verify(articles, never()).finishDraftRepair(any());
    }

    @Test
    void propagatesVersionConflictIfTheBaseMovesAfterReviewStarted() {
        RepairDraftRequest request = planRepair(SUFFIX);
        reviewReturns(supportedReplacement());
        doReturn(CommonResult.error(409, "草稿基准版本已变化")).when(articles).finishDraftRepair(any());

        var error = assertThrows(IllegalStateException.class, () -> service.repairDraft(request));

        assertEquals("草稿基准版本已变化", error.getMessage());
        verify(articles, never()).adoptDraftVersion(any());
    }

    @Test
    void retriesAnInterruptedReviewAndReplaysTheCommittedResultWithoutCallingTheModel() {
        RepairDraftRequest request = planRepair(SUFFIX);
        when(reviewExecutor.execute(eq(reviewTask), any(), isNull(), any()))
                .thenThrow(new IllegalStateException("调用中断"))
                .thenReturn(new AiInvocationResult<>(new Assessment(List.of(supportedReplacement())), 0, 0, 0, "test"));
        assertThrows(IllegalStateException.class, () -> service.repairDraft(request));
        verify(articles, never()).finishDraftRepair(any());

        var completed = service.repairDraft(request);
        var written = ArgumentCaptor.forClass(FinishDraftRepairRequest.class);
        verify(articles).finishDraftRepair(written.capture());
        var committed = CommonResult.success(new DraftRepairRunResult(written.getValue().resultJson(), 7));
        when(articles.startDraftRepair(any())).thenReturn(committed);
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(7).currentVersionNo(9).content("已更换正文").build()));
        clearInvocations(reviewExecutor);

        var replay = new RepairDraftRequest(11, 24, 4, request.target(), request.replacement(), request.evidence(),
                request.evidenceFingerprint(), completed.operationId());
        assertEquals(completed, service.repairDraft(replay));
        when(articles.findCompletedDraftRepair(24, 7, 4, completed.operationId())).thenReturn(committed);
        assertEquals(completed, service.recoverCompletedRepair(24, 7, 4, completed.operationId()));

        var starts = ArgumentCaptor.forClass(StartDraftRepairRequest.class);
        verify(articles, times(3)).startDraftRepair(starts.capture());
        assertEquals(List.of(starts.getValue(), starts.getValue(), starts.getValue()), starts.getAllValues());
        verify(articles).finishDraftRepair(any());
        verifyNoInteractions(reviewExecutor);
    }

    @Test
    void interruptionAsReviewReturnsLeavesTheRunUncommittedAndRetryUsesItsOriginalId() {
        var request = planRepair(SUFFIX);
        var reviewed = new AiInvocationResult<>(new Assessment(List.of(supportedReplacement())), 0, 0, 0, "test");
        when(reviewExecutor.execute(eq(reviewTask), any(), isNull(), any()))
                .thenAnswer(call -> {
                    Thread.currentThread().interrupt();
                    return reviewed;
                }).thenReturn(reviewed);

        try {
            assertThrows(StreamingCancelledException.class, () -> service.repairDraft(request));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(articles, never()).finishDraftRepair(any());

        var completed = service.repairDraft(request);
        var starts = ArgumentCaptor.forClass(StartDraftRepairRequest.class);
        verify(articles, times(2)).startDraftRepair(starts.capture());
        assertEquals(starts.getAllValues().get(0), starts.getValue());
        assertEquals(starts.getValue().operationId(), completed.operationId());
        verify(articles).finishDraftRepair(any());
    }

    @Test
    void cancellationFromTheApprovalControlsTheModelAndPreventsCommit() {
        var request = planRepair(SUFFIX);
        var control = new AgentRunControl("7", 11, "approval-attempt");
        when(reviewExecutor.execute(eq(reviewTask), any(), isNull(), eq(control)))
                .thenAnswer(call -> {
                    control.cancel("stop requested");
                    return new AiInvocationResult<>(new Assessment(List.of(supportedReplacement())), 0, 0, 0, "test");
                });

        assertThrows(StreamingCancelledException.class, () -> service.repairDraft(request, control));
        verify(reviewExecutor).execute(eq(reviewTask), any(), isNull(), eq(control));
        verify(articles, never()).finishDraftRepair(any());
    }

    private RepairDraftRequest planRepair(String suffix) {
        loadReviewDraft(PREFIX + ORIGINAL_CLAIM + suffix);
        List<Evidence> evidence = List.of(BENCHMARK);
        reviewReturns(new ClaimAssessment(ORIGINAL_CLAIM, SupportStatus.INSUFFICIENT, "原文仅报告固定负载下的 P95。",
                List.of(new Quote("benchmark", SOURCE_QUOTE))));
        var initial = service.reviewDraft(new ReviewDraftRequest(11, 24, 4, evidence));
        when(articles.startDraftRepair(any())).thenReturn(CommonResult.success(new DraftRepairRunResult(null, null)));
        when(articles.finishDraftRepair(any())).thenAnswer(call -> {
            FinishDraftRepairRequest finished = call.getArgument(0);
            return CommonResult.success(new DraftRepairRunResult(finished.resultJson(), finished.candidate() == null ? null : 7));
        });
        return new RepairDraftRequest(11, 24, 4, initial.findings().get(0), REPLACEMENT,
                evidence, initial.evidenceFingerprint());
    }

    private ClaimAssessment supportedReplacement() {
        return new ClaimAssessment(REPLACEMENT, SupportStatus.SUPPORTED, "使用了与原文相同的指标和负载条件。",
                List.of(new Quote("benchmark", SOURCE_QUOTE)));
    }

    @Test
    void returnsVersionedBookFactAnnotationsFromTheLabelledFixture() throws Exception {
        var mapper = JsonUtil.getObjectMapper();
        try (var fixture = getClass().getResourceAsStream("/writing/chapter-numeric-facts.json")) {
            var json = mapper.readTree(fixture);
            var catalogue = List.of(mapper.treeToValue(json.path("catalogue").get(0), Fact.class));
            for (var example : json.path("cases")) {
                String markdown = example.path("markdown").asText();
                String title = example.path("title").asText();
                when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                        .draftId(24).userId(7).currentVersionNo(4).title(title).content(markdown).build()));
                when(reviewExecutor.execute(eq(factTask), any())).thenAnswer(call -> {
                    var request = factTask.createRequest(call.getArgument(1));
                    var input = mapper.readTree(request.getMessages().get(0).getContent());
                    assertEquals(markdown, input.path("content").asText());
                    assertEquals(title, input.path("title").asText());
                    assertEquals(json.path("catalogue"), input.path("catalogue"));
                    var modelResponse = mapper.createObjectNode();
                    modelResponse.set("candidates", example.path("expected"));
                    return new AiInvocationResult<>(factTask.parseResponse(modelResponse.toString()), 100, 24, 30, "test");
                });
                var report = service.proposeFacts(new ProposeDraftFactsRequest(11, 24, 4, catalogue));
                assertEquals(example.path("expected").size(), report.proposals().size(), example.path("id").asText());
                assertTrue(report.rejected().isEmpty());
                assertEquals(100, report.usage().tokenInput());
                for (var proposal : report.proposals()) {
                    var expected = example.path("expected").get(0);
                    assertEquals(expected.path("factId").asText(), proposal.factId());
                    assertEquals(expected.path("scope").asText(), proposal.scope());
                    assertEquals(expected.path("unit").asText(), proposal.unit());
                    assertEquals(expected.path("value").asText(), proposal.value());
                    assertEquals(expected.path("quote").asText(), proposal.quote());
                    assertEquals(4, proposal.versionNo());
                    assertEquals(markdown.indexOf(proposal.quote()), proposal.startOffset());
                    assertEquals(proposal.quote(), markdown.substring(proposal.startOffset(), proposal.endOffset()));
                }
            }
            verify(articles, times(json.path("cases").size() * 2)).getDraftDetail(24);
        }
        verify(articles, never()).createDraftVersion(any());
        verify(articles, never()).saveDraftReview(any());
    }

    @Test
    void reportsRejectedModelProposalsAndYieldsOnlyCopyableApiAnnotations() throws Exception {
        loadReviewDraft("📨\n固定负载实测为 40 ms。\n重复 30 ms。\n重复 30 ms。\n样例 400 ms。");
        var candidates = factTask.parseResponse("""
                {"candidates":[
                  {"factId":"latency","scope":"fixed","unit":"ms","value":"40","quote":"固定负载实测为 40 ms。"},
                  {"factId":"latency","scope":"burst","unit":"ms","value":"40","quote":"固定负载实测为 40 ms。"},
                  {"factId":"latency","scope":"fixed","unit":"ms","value":"20","quote":"固定负载实测为 20 ms。"},
                  {"factId":"latency","scope":"fixed","unit":"ms","value":"30","quote":"重复 30 ms。"},
                  {"factId":"latency","scope":"fixed","unit":"ms","value":"40","quote":"样例 40"}
                ]}""");
        when(reviewExecutor.execute(eq(factTask), any()))
                .thenReturn(new AiInvocationResult<>(candidates, 90, 45, 12, "test"));

        var request = new ProposeDraftFactsRequest(11, 24, 4, List.of(new Fact("latency", "fixed", "ms", "固定负载实测")));
        var report = service.proposeFacts(request);
        assertEquals(List.of(Reason.UNKNOWN_FACT, Reason.QUOTE_NOT_FOUND, Reason.QUOTE_AMBIGUOUS, Reason.VALUE_NOT_IN_QUOTE),
                report.rejected().stream().map(item -> item.reason()).toList());
        assertEquals(1, report.proposals().size());

        var mvc = MockMvcBuilders.standaloneSetup(new DraftWorkflowController(service)).build();
        mvc.perform(post("/agent/draft/facts/propose").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtil.toJsonString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ruleVersion").value(DraftFactProposalTask.RULE_VERSION))
                .andExpect(jsonPath("$.data.proposals[0].startOffset").value(3))
                .andExpect(jsonPath("$.data.proposals[0].versionNo").value(4))
                .andExpect(jsonPath("$.data.rejected[3].index").value(4));
    }

    @Test
    void rejectsPreciseEditsWhenTheDraftIsForAnotherArticle() {
        var session = AgentSessionDO.builder().id(11).userId(7).targetDraftId(24).targetArticleId(42).build();
        when(plans.requireOwnedSession(eq(11), isNull())).thenReturn(session);
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).articleId(43).userId(7).currentVersionNo(4).content("原稿正文").build()));
        assertThrows(IllegalArgumentException.class, () -> service.preciseEdit(11, 24, 4,
                new PreciseDraftEdit("原稿", "修改"), "8970b8ab-95b8-47a1-88d8-f18fb2314ccd"));
        verify(articles, never()).createDraftVersion(any());
    }

    @Test
    void rejectsUnlinkedForeignAndStaleDraftsBeforeCallingTheProposalModel() {
        var catalogue = List.of(new Fact("latency", "fixed", "ms", "固定负载实测"));
        assertThrows(IllegalArgumentException.class, () -> service.proposeFacts(new ProposeDraftFactsRequest(11, 25, 4, catalogue)));
        assertThrows(IllegalArgumentException.class, () -> service.proposeFacts(new ProposeDraftFactsRequest(11, 24, 3, catalogue)));
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(8).currentVersionNo(4).content("其他作者的稿件").build()));
        assertThrows(IllegalArgumentException.class, () -> service.proposeFacts(new ProposeDraftFactsRequest(11, 24, 4, catalogue)));
        verifyNoInteractions(reviewExecutor);
    }

    @Test
    void detectsAdoptionDuringProposalAndRejectsDuplicateCatalogueKeys() {
        var fact = new Fact("latency", "fixed", "ms", "固定负载实测");
        assertThrows(IllegalArgumentException.class, () -> service.proposeFacts(
                new ProposeDraftFactsRequest(11, 24, 4, List.of(fact, fact))));
        verifyNoInteractions(reviewExecutor);
        var newer = DraftDetailDTO.builder().draftId(24).userId(7).currentVersionNo(5).content("新版本").build();
        when(reviewExecutor.execute(eq(factTask), any())).thenAnswer(call -> {
            when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(newer));
            return new AiInvocationResult<>(new DraftFactProposalTask.Assessment(List.of()), 1, 1, 1, "test");
        });
        var failure = assertThrows(IllegalArgumentException.class,
                () -> service.proposeFacts(new ProposeDraftFactsRequest(11, 24, 4, List.of(fact))));
        assertTrue(failure.getMessage().contains("基准版本已变化"));
    }

    private void loadReviewDraft(String content) {
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(7).currentVersionNo(4).title("原标题").summary("原摘要").content(content).build()));
    }

    @Test
    void rejectsAnUnarchivedReviewWhenDraftChangesDuringAssessment() {
        var newer = DraftDetailDTO.builder().draftId(24).userId(7).currentVersionNo(5).content("新版本").build();
        when(reviewExecutor.execute(eq(reviewTask), any(), isNull(), any())).thenAnswer(call -> {
            assertEquals("原稿正文", call.<DraftEvidenceReviewTask.Input>getArgument(1).content());
            when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(newer));
            return new AiInvocationResult<>(new Assessment(List.of()), 1, 1, 1, "test");
        });

        var failure = assertThrows(IllegalArgumentException.class,
                () -> service.reviewDraft(new ReviewDraftRequest(11, 24, 4, List.of())));

        assertTrue(failure.getMessage().contains("基准版本已变化"));
        verify(articles, never()).saveDraftReview(any());
    }

    private void reviewReturns(ClaimAssessment... findings) {
        when(reviewExecutor.execute(eq(reviewTask), any(), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new Assessment(List.of(findings)), 0, 0, 0, "test"));
    }

    private OptimizeDraftRequest request(DraftEditMode mode, int baseVersion) {
        OptimizeDraftRequest request = new OptimizeDraftRequest();
        request.setSessionId(11);
        request.setDraftId(24);
        request.setBaseVersionNo(baseVersion);
        request.setInstruction("调整结构");
        request.setEditMode(mode);
        return request;
    }
}
