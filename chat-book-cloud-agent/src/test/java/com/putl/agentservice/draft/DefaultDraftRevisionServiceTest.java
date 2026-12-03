package com.putl.agentservice.draft;

import com.putl.agentservice.api.http.DraftWorkflowController;
import com.putl.agentservice.chat.ChatSceneRouter;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Assessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.ClaimAssessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Quote;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.DraftReviewReport.EvidenceReference;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.runtime.WritingAgentRuntime;
import com.putl.agentservice.runtime.DraftRewriteLoop;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DefaultDraftRevisionServiceTest {

    private final ModelTaskGateway tasks = mock(ModelTaskGateway.class);
    private final DraftRewriteLoop loop = mock(DraftRewriteLoop.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final WritingAgentRuntime runtime = new WritingAgentRuntime(mock(ChatSceneRouter.class), tasks, loop);
    private final ModelTaskExecutor reviewExecutor = mock(ModelTaskExecutor.class);
    private final DraftEvidenceReviewTask reviewTask = new DraftEvidenceReviewTask(new AgentModelProperties(),
            new ModelRequestFactory(), new PromptTemplateService(new PromptTemplateLoader()),
            new AgentMessageAssembler(), new ModelResponseParser());
    private final DefaultDraftRevisionService service = new DefaultDraftRevisionService(runtime, tasks, plans, articles,
            new DraftEvidenceReview(reviewExecutor, reviewTask));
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
    void polishUsesOneModelRequestAndSavesAgainstTheLoadedVersion() {
        when(tasks.optimizeDraft(any(ModelTaskContext.class)))
                .thenReturn(new AiInvocationResult<>(candidate, 0, 0, 0, "test"));
        when(articles.createDraftVersion(any())).thenReturn(CommonResult.success(
                CreateDraftResponse.builder().draftId(24).versionNo(6).build()));

        DraftOptimizeResponse result = service.optimizeDraft(request(DraftEditMode.POLISH, 4));

        verify(tasks).optimizeDraft(any(ModelTaskContext.class));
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
        Evidence source = new Evidence("benchmark", "v2", "第 4 页", "实验结果。" + quote);
        loadReviewDraft(content);
        when(reviewExecutor.execute(eq(reviewTask), any(ModelTaskContext.class))).thenAnswer(call -> {
            var modelRequest = reviewTask.createRequest(call.getArgument(1));
            var input = JsonUtil.getObjectMapper().readTree(modelRequest.getMessages().get(0).getContent());
            assertEquals(content, input.path("content").asText());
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
        assertEquals("evidence-support-v1", report.ruleVersion());
        var finding = report.findings().get(0);
        assertEquals(content.indexOf(claim), finding.startOffset());
        assertEquals(claim, content.substring(finding.startOffset(), finding.endOffset()));
        assertEquals(SupportStatus.INSUFFICIENT, finding.status());
        assertEquals(List.of(new EvidenceReference("benchmark", "v2", "第 4 页", quote)), finding.evidence());
        verify(reviewExecutor).execute(eq(reviewTask), any(ModelTaskContext.class));
        verify(articles, never()).createDraftVersion(any());
    }

    @Test
    void reviewEndpointReturnsMissingEvidenceWithoutWritingAVersion() throws Exception {
        reviewReturns(new ClaimAssessment("原稿正文", SupportStatus.MISSING, "缺少相关来源。", List.of()));

        MockMvcBuilders.standaloneSetup(new DraftWorkflowController(mock(FirstDraftService.class), service)).build()
                .perform(post("/agent/draft/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":11,\"draftId\":24,\"baseVersionNo\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.baseVersionNo").value(4))
                .andExpect(jsonPath("$.data.findings[0].status").value("MISSING"))
                .andExpect(jsonPath("$.data.findings[0].evidence").isEmpty());

        verify(articles, never()).createDraftVersion(any());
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

    private void loadReviewDraft(String content) {
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(7).currentVersionNo(4).title("原标题").content(content).build()));
    }

    private void reviewReturns(ClaimAssessment finding) {
        when(reviewExecutor.execute(eq(reviewTask), any(ModelTaskContext.class)))
                .thenReturn(new AiInvocationResult<>(new Assessment(List.of(finding)), 0, 0, 0, "test"));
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
