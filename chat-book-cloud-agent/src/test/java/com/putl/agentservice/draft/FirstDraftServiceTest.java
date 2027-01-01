package com.putl.agentservice.draft;

import com.putl.agentservice.api.ActiveStreams;
import com.putl.agentservice.api.websocket.draft.DraftDelivery;
import com.putl.agentservice.book.BookDraftService;
import com.putl.agentservice.book.BookWritingPlan;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Assessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.ClaimAssessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Quote;
import com.putl.agentservice.client.task.FirstDraftTask;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.enums.AgentAssistantAction;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.DraftReadiness;
import com.putl.agentservice.mapper.FirstDraftSectionMapper;
import com.putl.agentservice.mapper.FirstDraftSectionMapper.Key;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.GenerateDraftRequest.GenerationMode;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.model.vo.DraftReviewReport.EvidenceReference;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue.Code;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.ChatSceneRouter;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.tool.ToolExecutor;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FirstDraftServiceTest {
    private static final SocketPeer PEER = new SocketPeer("1", "tab");

    @Mock
    private WritingPlanService writingPlans;

    @Mock
    private ModelTaskExecutor manuscriptEngine;

    @Mock
    private ArticleClient articleClient;

    @Mock
    private NotebookSummaryStore notebookSummaryStore;

    @Mock
    private MessagePublisher messagePublisher;

    @Mock
    private ChatSceneRouter agentSceneRouter;

    @Mock
    private ModelTaskExecutor sectionEngine;

    private final FirstDraftTask sectionTask = new FirstDraftTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), new PromptTemplateLoader());

    @Mock
    private ArticleSummaryTask summaryTask;

    @Mock
    private DraftEvidenceReviewTask evidenceTask;

    @Mock
    private ToolExecutor tools;

    private final Map<Key, ArticleDraftResult> checkpointRows = new HashMap<>();
    private FirstDraftService service;
    private DraftDelivery delivery;

    @BeforeEach
    void setUp() {
        Executor directExecutor = Runnable::run;
        var streams = new ActiveStreams(directExecutor, org.mockito.Mockito.mock(DistributedRunCancellation.class));
        var sections = new SectionalFirstDraft(sectionEngine, sectionTask, summaryTask, new FirstDraftSectionMapper() {
                @Override
                public ArticleDraftResult find(Key key) {
                    return checkpointRows.get(key);
                }

                @Override
                public void saveIfAbsent(Key key, ArticleDraftResult draft) {
                    checkpointRows.putIfAbsent(key, draft);
                }
            }, new SectionContentReview(sectionEngine, evidenceTask));
        service = new FirstDraftService(writingPlans, tools, articleClient, notebookSummaryStore, agentSceneRouter,
                new ManuscriptWriter(manuscriptEngine, sectionTask), sections);
        delivery = new DraftDelivery(service, tools, messagePublisher, streams);

        org.mockito.Mockito.lenient().when(sectionEngine.execute(eq(evidenceTask), any(), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new Assessment(List.of(), true, "覆盖节目标"), 1, 1, 1, "test"));

        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(11).userId(1).build());
        org.mockito.Mockito.lenient().when(writingPlans.requireConfirmedPlan(any(AgentSessionDO.class), anyInt()))
                .thenReturn(new WritingPlan("已确认目标", "", List.of("结构"), null, null, null));
        org.mockito.Mockito.lenient().when(writingPlans.commitFirstDraft(anyInt(),
                org.mockito.ArgumentMatchers.nullable(String.class), anyInt(), any())).thenAnswer(invocation -> {
            Supplier<CreateDraftResponse> create = invocation.getArgument(3);
            CreateDraftResponse created = create.get();
            return new WritingPlanService.DraftCommit(created.getDraftId(), created);
        });
        org.mockito.Mockito.lenient().when(notebookSummaryStore.getNotebook(anyInt()))
                .thenReturn(NotebookSummary.builder().build());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "101, 42, 2, 1, DRAFT",
            "102, 42, 1, 1, DRAFT",
            "101, 43, 1, 1, DRAFT",
            "101,   , 1, 1, DRAFT",
            "101, 42, 1, 0, DRAFT",
            "101, 42, 1, 1, DELETED",
            "101, 42, 1, 1, UNKNOWN"
    })
    void neverReturnsAnUnrelatedOrUnreadableExistingDraft(int draftId, Integer articleId, int userId,
                                                         int version, String status) {
        var session = AgentSessionDO.builder().id(11).userId(1).targetDraftId(101).targetArticleId(42).build();
        when(writingPlans.requireOwnedSession(11, "1")).thenReturn(session);
        when(articleClient.getDraftDetail(101)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(draftId).articleId(articleId).userId(userId).currentVersionNo(version).status(status).build()));

        assertThrows(IllegalStateException.class, this::generateForSession);
        verifyNoInteractions(manuscriptEngine, agentSceneRouter);
        verify(articleClient, never()).createDraft(any());
    }

    @Test
    void articleOnlySessionCannotBeReboundByGeneratingAnotherDraft() {
        when(writingPlans.requireOwnedSession(11, "1")).thenReturn(
                AgentSessionDO.builder().id(11).userId(1).targetArticleId(42).build());
        assertThrows(IllegalArgumentException.class, this::generateForSession);
        verifyNoInteractions(manuscriptEngine, articleClient);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void rechecksTheCommittedSessionBeforeReusingTheCurrentArticle(boolean reusedByArticleService) {
        var unbound = AgentSessionDO.builder().id(11).userId(1).build();
        var bound = AgentSessionDO.builder().id(11).userId(1).targetDraftId(101).targetArticleId(42).build();
        when(writingPlans.requireOwnedSession(11, "1")).thenReturn(unbound, bound);
        when(manuscriptEngine.execute(eq(sectionTask), any(FirstDraftTask.Manuscript.class), isNull(), any()))
                .thenReturn(sectionResult("标题", "摘要", "刚生成的内容"));
        var receipt = reusedByArticleService
                ? CreateDraftResponse.builder().draftId(101).articleId(42).versionNo(1).reused(true).build() : null;
        org.mockito.Mockito.doReturn(new WritingPlanService.DraftCommit(101, receipt)).when(writingPlans)
                .commitFirstDraft(eq(11), eq("1"), eq(2), any());
        when(articleClient.getDraftDetail(101)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(101).articleId(42).userId(1).sourceSessionId(10).currentVersionNo(3)
                .status("DRAFT").content("当前文章正文").build()));
        when(agentSceneRouter.draftGeneratedDecision(any())).thenReturn(SceneDecision.builder().build());

        var result = generateForSession();

        assertEquals(42, result.getArticleId());
        assertEquals(3, result.getVersionNo());
        assertEquals("当前文章正文", result.getContent());
        verify(writingPlans, times(2)).requireOwnedSession(11, "1");
    }

    private DraftGenerateResponse generateForSession() {
        var request = new GenerateDraftRequest();
        request.setSessionId(11);
        request.setPlanVersion(2);
        return service.stream("1", request, StreamingControl.noop(), null);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"0,,", "0,11,", "3,12,3", "3,11,4"})
    void approvedStreamRejectsManualOrUnrelatedDrafts(int approvedVersion, Integer sourceId, Integer sourceVersion) {
        var request = approvedRequest(approvedVersion);
        when(writingPlans.requireOwnedSession(11, "1")).thenReturn(boundSession());
        when(articleClient.getDraftDetail(101)).thenReturn(CommonResult.success(savedDraft(sourceId, sourceVersion)));

        assertThrows(IllegalArgumentException.class, () -> service.stream("1", request, StreamingControl.noop(), null));
        verifyNoInteractions(manuscriptEngine, agentSceneRouter);
        verify(articleClient, never()).createDraft(any());
    }

    @Test
    void aManualBindingDuringGenerationCannotBecomeTheApprovedResult() {
        var request = approvedRequest(0);
        when(writingPlans.requireOwnedSession(11, "1"))
                .thenReturn(AgentSessionDO.builder().id(11).userId(1).build(), boundSession());
        when(manuscriptEngine.execute(eq(sectionTask), any(FirstDraftTask.Manuscript.class), isNull(), any()))
                .thenReturn(sectionResult("标题", "摘要", "刚生成的内容"));
        when(writingPlans.commitToolFirstDraft(eq(11), eq("1"), any()))
                .thenReturn(new WritingPlanService.DraftCommit(101, null));
        when(articleClient.getDraftDetail(101)).thenReturn(CommonResult.success(savedDraft(null, null)));

        assertThrows(IllegalArgumentException.class, () -> service.stream("1", request, StreamingControl.noop(), null));
        verify(articleClient, never()).createDraft(any());
        verifyNoInteractions(agentSceneRouter);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 3})
    void approvedStreamReplaysItsOwnDraftEvenAfterLaterEdits(int version) {
        var request = approvedRequest(version);
        when(writingPlans.requireOwnedSession(11, "1")).thenReturn(boundSession());
        when(articleClient.getDraftDetail(101)).thenReturn(CommonResult.success(savedDraft(11, version)));
        when(agentSceneRouter.draftGeneratedDecision(any())).thenReturn(SceneDecision.builder().build());

        var result = service.stream("1", request, StreamingControl.noop(), null);
        assertEquals(101, result.getDraftId());
        assertEquals(5, result.getVersionNo());
        assertEquals(version == 0 ? null : Integer.valueOf(version), result.getPlanVersion());
        verifyNoInteractions(manuscriptEngine);
        verify(articleClient, never()).createDraft(any());
    }

    private GenerateDraftRequest approvedRequest(int version) {
        var request = new GenerateDraftRequest();
        request.setSessionId(11);
        request.setApprovalId("draft-approval");
        var plan = new WritingPlan("计划", "", List.of("结构"), null, null, null);
        when(tools.approvedDraftMaterial("1", request))
                .thenReturn(new FirstDraftAuthorization.ApprovedDraftMaterial(plan, version));
        return request;
    }

    private AgentSessionDO boundSession() {
        return AgentSessionDO.builder().id(11).userId(1).targetDraftId(101).targetArticleId(42).build();
    }

    private DraftDetailDTO savedDraft(Integer sourceId, Integer sourceVersion) {
        return DraftDetailDTO.builder().draftId(101).articleId(42).userId(1)
                .sourceSessionId(sourceId).sourcePlanVersion(sourceVersion).currentVersionNo(5).status("DRAFT").build();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void generateDraftByWebSocketShouldStreamAndPublishDoneEvent(boolean toolRun) {
        GenerateDraftRequest request = new GenerateDraftRequest();
        request.setSessionId(11);
        String goal = toolRun ? "Markdown 计划主题" : "已确认目标";
        if (toolRun) {
            request.setApprovalId("draft-approval");
            when(tools.approvedDraftMaterial("1", request)).thenReturn(
                    new FirstDraftAuthorization.ApprovedDraftMaterial(new WritingPlan(goal, "", List.of("结构"), null, null, null), 3));
            when(writingPlans.commitToolFirstDraft(eq(11), eq("1"), any())).thenAnswer(invocation -> {
                Supplier<CreateDraftResponse> create = invocation.getArgument(2);
                return new WritingPlanService.DraftCommit(101, create.get());
            });
        } else {
            request.setPlanVersion(2);
        }
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DRAFT)
                .nextScene(AgentSceneType.EDIT)
                .assistantAction(AgentAssistantAction.EDIT_DRAFT)
                .draftReadiness(DraftReadiness.READY)
                .build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), org.mockito.ArgumentMatchers.eq(true)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), org.mockito.ArgumentMatchers.eq(true)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            FirstDraftTask.Manuscript context = invocation.getArgument(1);
            assertEquals(goal, context.plan().goal());
            assertEquals(1, sectionTask.createRequest(context).getMessages().size());
            org.junit.jupiter.api.Assertions.assertTrue(context.instructions().contains("写作状态"));
            Consumer<String> chunkConsumer = invocation.getArgument(2, Consumer.class);
            chunkConsumer.accept("{\"title\":\"流式标题\"");
            chunkConsumer.accept(",\"content\":\"第一段\"}");
            return new AiInvocationResult<>(
                    ArticleDraftResult.builder()
                            .title("流式标题")
                            .summary(null)
                            .content("第一段")
                            .build(),
                    12,
                    34,
                    56,
                    "MiniMax-M2.7");
        }).when(manuscriptEngine).execute(eq(sectionTask), any(FirstDraftTask.Manuscript.class), any(), any());
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(101)
                .versionNo(1)
                .build()));

        delivery.generateDraftByWebSocket(PEER, request);

        if (toolRun) {
            verify(writingPlans, never()).requireConfirmedPlan(any(), any());
            verify(writingPlans, never()).commitFirstDraft(any(), any(), any(), any());
            verify(tools).requireCurrentDraftPlan("1", 11, 3);
            verify(articleClient).createDraft(org.mockito.ArgumentMatchers.argThat(
                    draft -> Integer.valueOf(3).equals(draft.getSourcePlanVersion())));
        }

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToSession(eq(PEER), payloadCaptor.capture());

        List<Object> allPayloads = payloadCaptor.getAllValues();
        assertTrue(allPayloads.stream().map(String::valueOf).anyMatch(payload -> payload.contains("\"type\":\"" + AgentStreamEventConstants.ARTIFACT_STARTED + "\"")));
        assertTrue(allPayloads.stream().map(String::valueOf).anyMatch(payload -> payload.contains("\"type\":\"" + AgentStreamEventConstants.ARTIFACT_DELTA + "\"")));
        assertTrue(allPayloads.stream().map(String::valueOf).anyMatch(payload -> payload.contains("\"type\":\"" + AgentStreamEventConstants.ARTIFACT_COMPLETED + "\"")));
        assertTrue(allPayloads.stream().map(String::valueOf).anyMatch(payload -> payload.contains("\"finalArtifact\"")));
        assertTrue(allPayloads.stream().map(String::valueOf).anyMatch(payload -> payload.contains("\"draftId\":101")));
        assertTrue(allPayloads.stream().map(String::valueOf).anyMatch(payload -> payload.contains("\"summary\":\"\"")));
        assertTrue(allPayloads.stream().map(String::valueOf).anyMatch(payload -> payload.contains("\"currentScene\":\"DRAFT\"")));
        assertTrue(allPayloads.stream().map(String::valueOf).anyMatch(payload -> payload.contains("\"nextScene\":\"EDIT\"")));
    }

    @Test
    void sectionalGenerationStreamsCompletedSectionsAndSavesOneAssembledDraft() throws Exception {
        WritingPlan plan = new WritingPlan("队列使用指南", "开发者", List.of("解释投递", "解释重试"),
                List.of("固定负载", "重试使用事件 ID"), List.of("给出例子"), List.of("吞吐量未知"));
        when(writingPlans.requireConfirmedPlan(any(AgentSessionDO.class), anyInt())).thenReturn(plan);
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DRAFT).nextScene(AgentSceneType.EDIT)
                .assistantAction(AgentAssistantAction.EDIT_DRAFT).draftReadiness(DraftReadiness.READY).build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), eq(true)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), eq(true)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        String body = "## 投递\n\n投递 \"订单\": 示例。\n\n## 重试\n\n使用事件 ID。";
        when(sectionEngine.execute(eq(sectionTask), any(), isNull(), any())).thenAnswer(call -> {
            FirstDraftTask.Section context = call.getArgument(1);
            assertEquals(plan, context.plan());
            var section = context.section();
            assertEquals("section-" + section.position(), section.id());
            assertEquals(plan.outline().get(section.position() - 1), section.objective());
            assertEquals(2, section.total());
            var modelRequest = sectionTask.createRequest(context);
            var input = JsonUtil.getObjectMapper().readTree(modelRequest.getMessages().get(0).getContent());
            assertEquals(section.objective(), input.path("section").path("objective").asText());
            assertEquals("吞吐量未知", input.path("plan").path("openQuestions").get(0).asText());
            assertTrue(modelRequest.getSystemPrompt().contains("只写 section.objective"));
            if (section.position() == 1) {
                assertEquals("", section.previousSummary());
                return sectionResult("投递", "介绍投递条件", "投递 \"订单\": 示例。");
            }
            assertEquals("介绍投递条件", section.previousSummary());
            return sectionResult("重试", "介绍重试", "使用事件 ID。");
        });
        when(sectionEngine.execute(eq(summaryTask), any(), isNull(), any())).thenAnswer(call -> {
            ArticleSummaryTask.Input context = call.getArgument(1);
            assertEquals(body, context.content());
            return new AiInvocationResult<>(new ArticleSummaryResponse("投递和重试指南"), 1, 2, 3, "test");
        });
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(101).versionNo(1).build()));

        delivery.generateDraftByWebSocket(PEER, sectionalRequest());

        var saved = ArgumentCaptor.forClass(CreateDraftRequest.class);
        verify(articleClient).createDraft(saved.capture());
        assertEquals(2, saved.getValue().getSourcePlanVersion());
        assertEquals("队列使用指南", saved.getValue().getTitle());
        assertEquals("投递和重试指南", saved.getValue().getSummary());
        assertEquals(body, saved.getValue().getContent());
        assertTrue(saved.getValue().getInstruction().contains("按节"));
        verifyNoInteractions(manuscriptEngine);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToSession(eq(PEER), events.capture());
        var mapper = JsonUtil.getObjectMapper();
        var preview = new StringBuilder();
        var sectionIds = new java.util.ArrayList<String>();
        for (var event : events.getAllValues()) {
            var json = mapper.readTree(String.valueOf(event));
            var data = json.path("data");
            if (json.path("type").asText().equals(AgentStreamEventConstants.ARTIFACT_DELTA)) {
                preview.append(data.path("chunk").asText());
            }
            if (data.has("sectionId")) sectionIds.add(data.path("sectionId").asText());
        }
        assertEquals(List.of("section-1", "section-2"), sectionIds);
        assertEquals(body, mapper.readTree(preview.toString()).path("content").asText());
    }

    @Test
    void aMissingLaterSectionDoesNotSaveAPartialArticle() {
        when(writingPlans.requireConfirmedPlan(any(AgentSessionDO.class), anyInt())).thenReturn(
                new WritingPlan("主题", "", List.of("第一节", "第二节"), null, null, null));
        when(sectionEngine.execute(eq(sectionTask), any(), isNull(), any()))
                .thenReturn(sectionResult("首节", "", "正文"))
                .thenReturn(sectionResult("次节", "", ""));
        var error = assertThrows(IllegalStateException.class, () -> service.generateDraft(sectionalRequest()));
        assertTrue(error.getMessage().contains("第 2 节"));
        verify(writingPlans, never()).commitFirstDraft(anyInt(), any(), anyInt(), any());
        verifyNoInteractions(articleClient);
    }

    @Test
    void repairsAStructuralIssueBeforeWritingTheCheckpointAndPreview() throws Exception {
        var draft = sectionResult("原节标题", "摘要", "# 重复的一级标题\n正文。");
        when(sectionEngine.execute(eq(sectionTask), any(), isNull(), any()))
                .thenReturn(draft).thenAnswer(call -> {
                    FirstDraftTask.Section context = call.getArgument(1);
                    var repair = context.repair();
                    assertEquals(draft.getData(), repair.candidate());
                    assertEquals("HEADING_LEVEL", repair.issues().get(0).code().name());
                    assertEquals(1, repair.issues().get(0).bodyLine());
                    var input = JsonUtil.getObjectMapper().readTree(sectionTask.createRequest(context).getMessages().get(0).getContent());
                    assertEquals("HEADING_LEVEL", input.path("repair").path("issues").get(0).path("code").asText());
                    return sectionResult("原节标题", "摘要", "### 小标题\n正文。");
                });
        when(sectionEngine.execute(eq(summaryTask), any(), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("摘要"), 1, 2, 3, "test"));
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(109).versionNo(1).build()));
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DRAFT).build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));

        delivery.generateDraftByWebSocket(PEER, sectionalRequest());

        verify(sectionEngine, times(2)).execute(eq(sectionTask), any(), isNull(), any());
        var saved = ArgumentCaptor.forClass(CreateDraftRequest.class);
        verify(articleClient).createDraft(saved.capture());
        assertEquals("## 原节标题\n\n### 小标题\n正文。", saved.getValue().getContent());
        assertEquals("### 小标题\n正文。", checkpointRows.get(new Key(11, 2, SectionalFirstDraft.RULE_VERSION, 1)).getContent());
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToSession(eq(PEER), events.capture());
        assertTrue(events.getAllValues().stream().map(String::valueOf).noneMatch(event -> event.contains("重复的一级标题")));
    }

    @Test
    void reportsStructuredIssuesWhenTheOneAllowedRepairStillFails() {
        when(sectionEngine.execute(eq(sectionTask), any(), isNull(), any()))
                .thenReturn(sectionResult("标题", "摘要", "# 误写"));

        delivery.generateDraftByWebSocket(PEER, sectionalRequest());

        verify(sectionEngine, times(2)).execute(eq(sectionTask), any(), isNull(), any());
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToSession(eq(PEER), events.capture());
        var failure = String.valueOf(events.getAllValues().get(events.getAllValues().size() - 1));
        assertTrue(failure.contains("artifact.failed"));
        assertTrue(failure.contains("\"sectionId\":\"section-1\""));
        assertTrue(failure.contains("\"code\":\"HEADING_LEVEL\""));
        assertTrue(failure.contains("\"bodyLine\":1"));
        assertTrue(checkpointRows.isEmpty());
        verifyNoInteractions(articleClient);
    }

    @Test
    void repairsUncoveredObjectivesAndUnsupportedClaimsBeforeSaving() {
        String excerpt = "固定负载测试的 P95 延迟下降 40%。";
        String overclaim = "所有负载的 P95 延迟下降 40%。";
        String missing = "生产故障率降低一半。";
        when(writingPlans.requireConfirmedPlan(any(AgentSessionDO.class), anyInt())).thenReturn(
                new WritingPlan("性能说明", "", List.of("交代测试条件"), List.of(excerpt), null, null));
        when(sectionEngine.execute(eq(sectionTask), any(), isNull(), any()))
                .thenReturn(sectionResult("性能", "", overclaim + "\n" + missing))
                .thenAnswer(call -> {
                    FirstDraftTask.Section context = call.getArgument(1);
                    var issues = context.repair().issues();
                    assertEquals(List.of(Code.OBJECTIVE_NOT_COVERED, Code.MATERIAL_INSUFFICIENT, Code.MATERIAL_MISSING),
                            issues.stream().map(issue -> issue.code()).toList());
                    assertEquals(1, issues.get(1).bodyLine());
                    assertEquals(overclaim, issues.get(1).claim());
                    assertEquals(excerpt, issues.get(1).evidence().get(0).quote());
                    assertEquals(2, issues.get(2).bodyLine());
                    return sectionResult("性能", "", excerpt);
                });
        when(sectionEngine.execute(eq(evidenceTask), any(), isNull(), any())).thenAnswer(call -> {
            DraftEvidenceReviewTask.Input context = call.getArgument(1);
            assertEquals("交代测试条件", context.section().objective());
            var sources = context.evidence();
            assertEquals(1, sources.size());
            assertEquals("plan-v2", sources.get(0).version());
            assertEquals(excerpt, sources.get(0).excerpt());
            var quote = new Quote(sources.get(0).sourceId(), excerpt);
            var assessment = context.content().equals(excerpt)
                    ? new Assessment(List.of(new ClaimAssessment(excerpt, SupportStatus.SUPPORTED, "符合条件", List.of(quote))), true, "已交代条件")
                    : new Assessment(List.of(new ClaimAssessment(overclaim, SupportStatus.INSUFFICIENT, "仅覆盖固定负载", List.of(quote)),
                            new ClaimAssessment(missing, SupportStatus.MISSING, "材料没有故障率", List.of())), false, "缺少测试条件");
            return new AiInvocationResult<>(assessment, 1, 1, 1, "test");
        });
        when(sectionEngine.execute(eq(summaryTask), any(), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("摘要"), 1, 2, 3, "test"));
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(109).versionNo(1).build()));
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DRAFT).build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));

        service.generateDraft(sectionalRequest());

        var saved = ArgumentCaptor.forClass(CreateDraftRequest.class);
        verify(articleClient).createDraft(saved.capture());
        assertEquals("## 性能\n\n" + excerpt, saved.getValue().getContent());
        assertEquals(excerpt, checkpointRows.get(new Key(11, 2, SectionalFirstDraft.RULE_VERSION, 1)).getContent());
    }

    @Test
    void rejectsInventedEvidenceEvenWhenReviewerCallsItSupported() {
        when(writingPlans.requireConfirmedPlan(any(AgentSessionDO.class), anyInt())).thenReturn(
                new WritingPlan("性能说明", "", List.of("说明性能"), List.of("只记录启动耗时"), null, null));
        String claim = "性能翻倍。";
        when(sectionEngine.execute(eq(sectionTask), any(), isNull(), any()))
                .thenReturn(sectionResult("性能", "", claim));
        when(sectionEngine.execute(eq(evidenceTask), any(), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new Assessment(List.of(new ClaimAssessment(claim, SupportStatus.SUPPORTED,
                        "错误的引文", List.of(new Quote("plan-material-1", claim)))), true, "达到目标"), 1, 1, 1, "test"));

        delivery.generateDraftByWebSocket(PEER, sectionalRequest());

        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToSession(eq(PEER), events.capture());
        assertTrue(String.valueOf(events.getAllValues().get(events.getAllValues().size() - 1)).contains("REVIEW_UNVERIFIABLE"));
        assertTrue(checkpointRows.isEmpty());
        verifyNoInteractions(articleClient);
    }

    @Test
    void replaysACheckpointThroughTheExistingWebSocketRequest() {
        var previous = new ArticleDraftResult("已完成的节", "前序摘要", "存档正文");
        checkpointRows.put(new Key(11, 2, SectionalFirstDraft.RULE_VERSION, 1), previous);
        when(sectionEngine.execute(eq(summaryTask), any(), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("摘要"), 1, 2, 3, "test"));
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(109).versionNo(1).build()));
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DRAFT).build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));

        delivery.generateDraftByWebSocket(PEER, sectionalRequest());

        verify(sectionEngine, never()).execute(eq(sectionTask), any(), isNull(), any());
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToSession(eq(PEER), events.capture());
        assertTrue(events.getAllValues().stream().map(String::valueOf).anyMatch(event -> event.contains("\"sectionReused\":true")));
        var saved = ArgumentCaptor.forClass(CreateDraftRequest.class);
        verify(articleClient).createDraft(saved.capture());
        assertEquals("## 已完成的节\n\n存档正文", saved.getValue().getContent());
    }

    @Test
    void cancellingASectionSkipsTheRestOfTheArticle() {
        when(sectionEngine.execute(eq(sectionTask), any(), isNull(), any())).thenAnswer(call -> {
            delivery.cancelDraftGenerationByWebSocket(PEER, sectionalRequest());
            return sectionResult("首节", "", "正文");
        });
        delivery.generateDraftByWebSocket(PEER, sectionalRequest());

        verify(sectionEngine, never()).execute(eq(summaryTask), any(), isNull(), any());
        assertTrue(checkpointRows.isEmpty());
        verifyNoInteractions(articleClient);
    }

    private GenerateDraftRequest sectionalRequest() {
        var request = new GenerateDraftRequest();
        request.setSessionId(11);
        request.setPlanVersion(2);
        request.setGenerationMode(GenerationMode.SECTIONAL);
        return request;
    }

    @Test
    void bookChapterRetryReusesCommittedChapterAndCompletedSection() {
        var book = new BookWritingPlan("delivery", "消息投递", "说明消息可靠性", "开发者",
                List.of("公共材料"), List.of("保留条件"), List.of(
                new BookWritingPlan.Chapter("send", "投递", "说明投递", List.of("投递入口"), null, null),
                new BookWritingPlan.Chapter("retry", "重试", "说明重试", List.of("前置条件", "实际重试"),
                        null, List.of("send")),
                new BookWritingPlan.Chapter("case", "案例", "应用概念", List.of("综合案例"), null, List.of("retry"))));
        var books = new BookDraftService(writingPlans, service, articleClient,
                new DraftEvidenceReview(sectionEngine, evidenceTask),
                org.mockito.Mockito.mock(com.putl.agentservice.notebook.PlanDocumentService.class));
        var plans = books.preview(book).chapters();
        Map<Integer, AgentSessionDO> chapterSessions = Map.of(
                11, AgentSessionDO.builder().id(11).userId(1).build(),
                12, AgentSessionDO.builder().id(12).userId(1).build(),
                13, AgentSessionDO.builder().id(13).userId(1).build());
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenAnswer(call -> chapterSessions.get(call.<Integer>getArgument(0)));
        when(writingPlans.requireConfirmedPlan(any(AgentSessionDO.class), eq(2))).thenAnswer(call -> {
            AgentSessionDO session = call.getArgument(0);
            return plans.get(session.getId() - 11).plan();
        });
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder().build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));

        var requestedSections = new java.util.ArrayList<String>();
        when(sectionEngine.execute(eq(sectionTask), any(), isNull(), any())).thenAnswer(call -> {
            FirstDraftTask.Section context = call.getArgument(1);
            String objective = context.section().objective();
            if ("实际重试".equals(objective) && !requestedSections.contains(objective)) {
                requestedSections.add(objective);
                throw new IllegalStateException("模型连接中断");
            }
            requestedSections.add(objective);
            return sectionResult(objective, "说明 " + objective, "正文 " + objective);
        });
        when(sectionEngine.execute(eq(summaryTask), any(), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("章摘要"), 1, 2, 3, "test"));
        when(articleClient.createDraft(any())).thenAnswer(call -> {
            CreateDraftRequest request = call.getArgument(0);
            int draftId = 100 + request.getSourceSessionId();
            chapterSessions.get(request.getSourceSessionId()).setTargetDraftId(draftId);
            return CommonResult.success(CreateDraftResponse.builder().draftId(draftId).versionNo(1).build());
        });
        var existingDraft = DraftDetailDTO.builder().draftId(111).userId(1).currentVersionNo(1).status("DRAFT").build();
        when(articleClient.getDraftDetail(111)).thenReturn(CommonResult.success(existingDraft));

        var first = new BookDraftService.GenerateChapterRequest(book, "send", 11, 2);
        var second = new BookDraftService.GenerateChapterRequest(book, "retry", 12, 2);
        var third = new BookDraftService.GenerateChapterRequest(book, "case", 13, 2);
        assertThrows(IllegalArgumentException.class, () -> books.generate(
                new BookDraftService.GenerateChapterRequest(book, "retry", 11, 2)));
        var savedFirst = books.generate(first);
        assertThrows(IllegalStateException.class, () -> books.generate(second));
        assertEquals(savedFirst, books.generate(first));
        var savedSecond = books.generate(second);
        var savedThird = books.generate(third);

        assertEquals(List.of(111, 112, 113), List.of(savedFirst.draftId(), savedSecond.draftId(), savedThird.draftId()));
        assertEquals(1, savedSecond.versionNo());
        assertEquals(List.of("send"), savedSecond.prerequisiteChapterIds());
        assertEquals(List.of("投递入口", "前置条件", "实际重试", "实际重试", "综合案例"), requestedSections);
        verify(articleClient, times(3)).createDraft(any());
        verifyNoInteractions(manuscriptEngine);
    }

    @Test
    void replaysSectionGenerationAndVerbatimEvidenceReviewWithPublishedSource() throws Exception {
        HttpRetryFixture fixture;
        try (var input = getClass().getResourceAsStream("/writing/http-retry-source-fixture.json")) {
            fixture = JsonUtil.getObjectMapper().readValue(input, HttpRetryFixture.class);
        }
        when(writingPlans.requireConfirmedPlan(any(AgentSessionDO.class), anyInt())).thenReturn(fixture.plan());
        var problem = new ClaimAssessment(fixture.rejectedClaim(), SupportStatus.INSUFFICIENT,
                "将自动重试限制收窄到代理", List.of(new Quote("plan-material-2", fixture.plan().materials().get(1))));
        when(sectionEngine.execute(eq(sectionTask), any(), isNull(), any())).thenAnswer(call -> {
            FirstDraftTask.Section context = call.getArgument(1);
            var section = context.section();
            var expected = fixture.sections().get(section.position() - 1);
            assertEquals(fixture.plan().outline().get(section.position() - 1), section.objective());
            if (section.position() == 2) {
                assertEquals(fixture.sections().get(0).claim(), section.previousSummary());
                if (context.repair() == null) {
                    return sectionResult(expected.title(), "", fixture.rejectedClaim());
                }
                var issues = context.repair().issues();
                assertEquals(1, issues.size());
                assertEquals(Code.MATERIAL_INSUFFICIENT, issues.get(0).code());
                assertEquals(1, issues.get(0).bodyLine());
                assertEquals(fixture.rejectedClaim(), issues.get(0).claim());
            }
            return sectionResult(expected.title(), expected.claim(), expected.claim());
        });
        when(sectionEngine.execute(eq(evidenceTask), any(), isNull(), any())).thenAnswer(call -> {
            DraftEvidenceReviewTask.Input context = call.getArgument(1);
            assertEquals(fixture.plan().materials(), context.evidence().stream().map(Evidence::excerpt).toList());
            List<ClaimAssessment> findings = context.content().equals(fixture.rejectedClaim()) ? List.of(problem) : List.of();
            return new AiInvocationResult<>(new Assessment(findings, true, "覆盖节目标"), 1, 2, 3, "test");
        });
        when(sectionEngine.execute(eq(summaryTask), any(), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("HTTP 方法与代理重试"), 1, 2, 3, "test"));
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(109).versionNo(1).build()));
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DRAFT).build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));

        var generated = service.generateDraft(sectionalRequest());

        verify(sectionEngine, times(3)).execute(eq(sectionTask), any(), isNull(), any());
        assertEquals(2, checkpointRows.size());
        var saved = ArgumentCaptor.forClass(CreateDraftRequest.class);
        verify(articleClient).createDraft(saved.capture());
        String content = saved.getValue().getContent();
        assertEquals(generated.getContent(), content);
        assertEquals(2, saved.getValue().getSourcePlanVersion());
        var expectedContent = fixture.sections().stream()
                .map(section -> "## " + section.title() + "\n\n" + section.claim()).toList();
        assertEquals(String.join("\n\n", expectedContent), content);

        var articleEvidenceTask = new DraftEvidenceReviewTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), new PromptTemplateLoader());
        var assessments = IntStream.range(0, fixture.sections().size()).mapToObj(position -> {
            var source = fixture.evidence().get(position);
            return new ClaimAssessment(fixture.sections().get(position).claim(), SupportStatus.SUPPORTED,
                    "规范原文支持限定范围内的断言", List.of(new Quote(source.sourceId(), source.excerpt())));
        }).toList();
        when(sectionEngine.execute(eq(articleEvidenceTask), any(), isNull(), any())).thenAnswer(call -> {
            DraftEvidenceReviewTask.Input context = call.getArgument(1);
            assertEquals(content, context.content());
            assertEquals(fixture.evidence(), context.evidence());
            return new AiInvocationResult<>(new DraftEvidenceReviewTask.Assessment(assessments), 1, 2, 3, "test");
        });
        var draft = DraftDetailDTO.builder().draftId(generated.getDraftId()).currentVersionNo(generated.getVersionNo())
                .title(generated.getTitle()).summary(generated.getSummary()).content(content).build();
        var report = new DraftEvidenceReview(sectionEngine, articleEvidenceTask).review(draft, fixture.evidence());

        assertEquals(generated.getDraftId(), report.draftId());
        assertEquals(generated.getVersionNo(), report.baseVersionNo());
        assertTrue(report.evidenceFingerprint().matches("[0-9a-f]{64}"));
        assertEquals(2, report.findings().size());
        for (int position = 0; position < report.findings().size(); position++) {
            var finding = report.findings().get(position);
            var source = fixture.evidence().get(position);
            assertEquals(fixture.sections().get(position).claim(), content.substring(finding.startOffset(), finding.endOffset()));
            assertEquals(SupportStatus.SUPPORTED, finding.status());
            assertEquals(List.of(new EvidenceReference(source.sourceId(), source.version(), source.locator(),
                            source.excerpt(), 0, source.excerpt().length())),
                    finding.evidence());
        }
    }

    private record HttpRetryFixture(WritingPlan plan, List<Evidence> evidence, List<FixtureSection> sections,
                                    String rejectedClaim) {
    }

    private record FixtureSection(String title, String claim) {
    }

    private AiInvocationResult<ArticleDraftResult> sectionResult(String title, String summary, String content) {
        return new AiInvocationResult<>(new ArticleDraftResult(title, summary, content), 1, 2, 3, "test");
    }

    @Test
    void generateDraftByWebSocketShouldPublishErrorEventWhenStreamFails() {
        when(manuscriptEngine.execute(eq(sectionTask), any(FirstDraftTask.Manuscript.class), any(), any()))
                .thenThrow(new IllegalStateException("Stream failed"));

        GenerateDraftRequest request = new GenerateDraftRequest();
        request.setSessionId(11);
        request.setPlanVersion(2);
        delivery.generateDraftByWebSocket(PEER, request);

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToSession(eq(PEER), payloadCaptor.capture());

        String lastPayload = String.valueOf(payloadCaptor.getAllValues().get(payloadCaptor.getAllValues().size() - 1));
        assertTrue(lastPayload.contains("\"type\":\"" + AgentStreamEventConstants.ARTIFACT_FAILED + "\""));
        assertTrue(lastPayload.contains("Stream failed"));
    }

    @Test
    void generateDraftShouldFailFastWhenArticleServiceReturnsEmptyPayload() {
        when(manuscriptEngine.execute(eq(sectionTask), any(FirstDraftTask.Manuscript.class), any(), any())).thenReturn(
                new AiInvocationResult<>(
                        ArticleDraftResult.builder()
                                .title("标题")
                                .summary("摘要")
                                .content("内容")
                                .build(),
                        1,
                        2,
                        3,
                        "MiniMax-M2.7"));
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(null));

        GenerateDraftRequest request = new GenerateDraftRequest();
        request.setSessionId(11);
        request.setPlanVersion(2);

        IllegalStateException exception = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> service.generateDraft(request));
        assertEquals("文章草稿保存失败", exception.getMessage());
    }

    @Test
    void cancelDraftGenerationByWebSocketShouldPublishStoppedEventAndSkipDone() throws Exception {
        CountDownLatch streamStarted = new CountDownLatch(1);
        doAnswer(invocation -> {
            streamStarted.countDown();
            while (true) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new StreamingCancelledException();
                }
            }
        }).when(manuscriptEngine).execute(eq(sectionTask), any(FirstDraftTask.Manuscript.class), any(), any());

        GenerateDraftRequest request = new GenerateDraftRequest();
        request.setSessionId(11);
        request.setPlanVersion(2);

        Thread generationThread = new Thread(() -> delivery.generateDraftByWebSocket(PEER, request));
        generationThread.start();

        assertTrue(streamStarted.await(1, TimeUnit.SECONDS));
        delivery.cancelDraftGenerationByWebSocket(PEER, request);
        generationThread.join(1000);

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToSession(eq(PEER), payloadCaptor.capture());

        List<String> allPayloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();
        assertTrue(allPayloads.stream().anyMatch(payload -> payload.contains("\"type\":\"" + AgentStreamEventConstants.ARTIFACT_STOPPED + "\"")));
        assertTrue(allPayloads.stream().noneMatch(payload -> payload.contains("\"type\":\"" + AgentStreamEventConstants.ARTIFACT_COMPLETED + "\"")));
        verify(articleClient, org.mockito.Mockito.never()).createDraft(any());
    }
}
