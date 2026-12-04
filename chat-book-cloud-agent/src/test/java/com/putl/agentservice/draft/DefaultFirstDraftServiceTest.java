package com.putl.agentservice.draft;

import com.putl.agentservice.chat.ChatSceneRouter;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.runtime.WritingAgentRuntime;
import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.enums.AgentAssistantAction;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.DraftReadiness;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.ClaimAssessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Quote;
import com.putl.agentservice.client.task.FirstDraftSectionReviewTask;
import com.putl.agentservice.client.task.FirstDraftSectionReviewTask.Assessment;
import com.putl.agentservice.client.task.FirstDraftTask;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.mapper.FirstDraftSectionMapper;
import com.putl.agentservice.mapper.FirstDraftSectionMapper.Key;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.GenerateDraftRequest.GenerationMode;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.DraftReviewReport.EvidenceReference;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue.Code;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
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
import java.util.stream.IntStream;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultFirstDraftServiceTest {

    @Mock
    private WritingPlanService writingPlans;

    @Mock
    private ModelTaskGateway modelTaskGateway;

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

    private final FirstDraftTask sectionTask = new FirstDraftTask(new AgentModelProperties(), new ModelRequestFactory(),
            new PromptTemplateService(new PromptTemplateLoader()), new AgentMessageAssembler(), new ModelResponseParser());
    private final FirstDraftSectionReviewTask reviewTask = new FirstDraftSectionReviewTask(new AgentModelProperties(),
            new ModelRequestFactory(), new PromptTemplateService(new PromptTemplateLoader()),
            new AgentMessageAssembler(), new ModelResponseParser());

    @Mock
    private ArticleSummaryTask summaryTask;

    private final Map<Key, ArticleDraftResult> checkpointRows = new HashMap<>();
    private DraftGenerationRegistry activeDraftGenerationRegistry;
    private DefaultFirstDraftService service;

    @BeforeEach
    void setUp() {
        Executor directExecutor = Runnable::run;
        activeDraftGenerationRegistry = new DraftGenerationRegistry();
        service = new DefaultFirstDraftService(
                writingPlans,
                new WritingAgentRuntime(agentSceneRouter, modelTaskGateway,
                        org.mockito.Mockito.mock(com.putl.agentservice.runtime.DraftRewriteLoop.class)),
                articleClient,
                notebookSummaryStore,
                messagePublisher,
                activeDraftGenerationRegistry,
                new SectionalFirstDraft(sectionEngine, sectionTask, reviewTask, summaryTask, new FirstDraftSectionMapper() {
                    @Override
                    public ArticleDraftResult find(Key key) {
                        return checkpointRows.get(key);
                    }

                    @Override
                    public void saveIfAbsent(Key key, ArticleDraftResult draft) {
                        checkpointRows.putIfAbsent(key, draft);
                    }
                }),
                directExecutor);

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
        org.mockito.Mockito.lenient().when(sectionEngine.execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(assessment(List.of()));
    }

    @Test
    void generateDraftByWebSocketShouldStreamAndPublishDoneEvent() {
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
            ModelTaskContext context = invocation.getArgument(0);
            org.junit.jupiter.api.Assertions.assertEquals("已确认目标", context.getWritingPlan().goal());
            org.junit.jupiter.api.Assertions.assertNull(context.getMessages());
            org.junit.jupiter.api.Assertions.assertTrue(context.getRuntimeInstructions().contains("写作状态"));
            Consumer<String> chunkConsumer = invocation.getArgument(1, Consumer.class);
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
        }).when(modelTaskGateway).generateDraft(any(ModelTaskContext.class), any(), any());
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(101)
                .versionNo(1)
                .build()));

        GenerateDraftRequest request = new GenerateDraftRequest();
        request.setSessionId(11);
        request.setPlanVersion(2);
        service.generateDraftByWebSocket("1", request);

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToUser(org.mockito.ArgumentMatchers.eq("1"), payloadCaptor.capture());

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
        when(sectionEngine.execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(1);
            assertEquals(plan, context.getWritingPlan());
            var section = context.getFirstDraftSection();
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
        when(sectionEngine.execute(eq(summaryTask), any(ModelTaskContext.class), isNull(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(1);
            assertEquals(body, context.getCurrentContent());
            return new AiInvocationResult<>(new ArticleSummaryResponse("投递和重试指南"), 1, 2, 3, "test");
        });
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(101).versionNo(1).build()));

        service.generateDraftByWebSocket("1", sectionalRequest());

        var saved = ArgumentCaptor.forClass(CreateDraftRequest.class);
        verify(articleClient).createDraft(saved.capture());
        assertEquals(2, saved.getValue().getSourcePlanVersion());
        assertEquals("队列使用指南", saved.getValue().getTitle());
        assertEquals("投递和重试指南", saved.getValue().getSummary());
        assertEquals(body, saved.getValue().getContent());
        assertTrue(saved.getValue().getInstruction().contains("按节"));
        verifyNoInteractions(modelTaskGateway);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToUser(eq("1"), events.capture());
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
        when(sectionEngine.execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any()))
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
        when(sectionEngine.execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(draft).thenAnswer(call -> {
                    ModelTaskContext context = call.getArgument(1);
                    var repair = context.getFirstDraftSectionRepair();
                    assertEquals(draft.getData(), repair.candidate());
                    assertEquals("HEADING_LEVEL", repair.issues().get(0).code().name());
                    assertEquals(1, repair.issues().get(0).bodyLine());
                    var input = JsonUtil.getObjectMapper().readTree(sectionTask.createRequest(context).getMessages().get(0).getContent());
                    assertEquals("HEADING_LEVEL", input.path("repair").path("issues").get(0).path("code").asText());
                    return sectionResult("原节标题", "摘要", "### 小标题\n正文。");
                });
        when(sectionEngine.execute(eq(summaryTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("摘要"), 1, 2, 3, "test"));
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(109).versionNo(1).build()));
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DRAFT).build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));

        service.generateDraftByWebSocket("1", sectionalRequest());

        verify(sectionEngine, times(2)).execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any());
        verify(sectionEngine, times(1)).execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any());
        var saved = ArgumentCaptor.forClass(CreateDraftRequest.class);
        verify(articleClient).createDraft(saved.capture());
        assertEquals("## 原节标题\n\n### 小标题\n正文。", saved.getValue().getContent());
        assertEquals("### 小标题\n正文。", checkpointRows.get(new Key(11, 2, SectionalFirstDraft.RULE_VERSION, 1)).getContent());
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToUser(eq("1"), events.capture());
        assertTrue(events.getAllValues().stream().map(String::valueOf).noneMatch(event -> event.contains("重复的一级标题")));
    }

    @Test
    void reportsStructuredIssuesWhenTheOneAllowedRepairStillFails() {
        when(sectionEngine.execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(sectionResult("标题", "摘要", "# 误写"));

        service.generateDraftByWebSocket("1", sectionalRequest());

        verify(sectionEngine, times(2)).execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any());
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToUser(eq("1"), events.capture());
        var failure = String.valueOf(events.getAllValues().get(events.getAllValues().size() - 1));
        assertTrue(failure.contains("artifact.failed"));
        assertTrue(failure.contains("\"sectionId\":\"section-1\""));
        assertTrue(failure.contains("\"code\":\"HEADING_LEVEL\""));
        assertTrue(failure.contains("\"bodyLine\":1"));
        assertTrue(checkpointRows.isEmpty());
        verifyNoInteractions(articleClient);
    }

    @Test
    void replaysACheckpointThroughTheExistingWebSocketRequest() {
        var previous = new ArticleDraftResult("已完成的节", "前序摘要", "存档正文");
        checkpointRows.put(new Key(11, 2, SectionalFirstDraft.RULE_VERSION, 1), previous);
        when(sectionEngine.execute(eq(summaryTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("摘要"), 1, 2, 3, "test"));
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(109).versionNo(1).build()));
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DRAFT).build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));

        service.generateDraftByWebSocket("1", sectionalRequest());

        verify(sectionEngine, never()).execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any());
        verify(sectionEngine, never()).execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any());
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToUser(eq("1"), events.capture());
        assertTrue(events.getAllValues().stream().map(String::valueOf).anyMatch(event -> event.contains("\"sectionReused\":true")));
        var saved = ArgumentCaptor.forClass(CreateDraftRequest.class);
        verify(articleClient).createDraft(saved.capture());
        assertEquals("## 已完成的节\n\n存档正文", saved.getValue().getContent());
    }

    @Test
    void repairsCoverageAndUnsupportedClaimsBeforeReleasingTheSection() throws Exception {
        var plan = new WritingPlan("性能报告", "", List.of("解释实测延迟和适用条件"),
                List.of("实测环境是测试集，P95 下降 20%"), null, List.of("生产延迟待验证"));
        when(writingPlans.requireConfirmedPlan(any(AgentSessionDO.class), anyInt())).thenReturn(plan);
        var issues = List.of(new Issue(Code.OBJECTIVE_GAP, null, "解释指标和适用条件"),
                new Issue(Code.UNSUPPORTED_CLAIM, 1, "当前材料仅支持测试集的 P95"),
                new Issue(Code.MATERIAL_GAP, null, "说明生产环境尚未测量"));
        var revised = sectionResult("实测延迟", "测试集 P95 下降 20%", "仅在测试集观测到 P95 下降 20%，生产延迟待验证。");
        when(sectionEngine.execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(sectionResult("实测延迟", "", "生产延迟下降 40%。"))
                .thenAnswer(call -> {
                    ModelTaskContext context = call.getArgument(1);
                    assertEquals(issues, context.getFirstDraftSectionRepair().issues());
                    return revised;
                });
        when(sectionEngine.execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any()))
                .thenAnswer(call -> {
                    ModelTaskContext context = call.getArgument(1);
                    var input = JsonUtil.getObjectMapper().readTree(reviewTask.createRequest(context).getMessages().get(0).getContent());
                    assertEquals("解释实测延迟和适用条件", input.get("objective").asText());
                    assertEquals("实测环境是测试集，P95 下降 20%", input.get("materials").get(0).asText());
                    assertEquals("生产延迟待验证", input.get("openQuestions").get(0).asText());
                    assertTrue(checkpointRows.isEmpty());
                    return assessment(context.getCurrentContent().contains("40%") ? issues : List.of());
                });
        when(sectionEngine.execute(eq(summaryTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("限于测试集"), 1, 2, 3, "test"));
        when(articleClient.createDraft(any())).thenReturn(CommonResult.success(CreateDraftResponse.builder()
                .draftId(109).versionNo(1).build()));
        when(agentSceneRouter.draftGeneratedDecision(any(NotebookSummary.class))).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DRAFT).build());
        when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));
        when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), eq(true)))
                .thenAnswer(call -> call.getArgument(0));

        service.generateDraftByWebSocket("1", sectionalRequest());

        verify(sectionEngine, times(2)).execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any());
        verify(articleClient).createDraft(any());
        assertEquals(revised.getData(), checkpointRows.get(new Key(11, 2, SectionalFirstDraft.RULE_VERSION, 1)));
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToUser(eq("1"), events.capture());
        assertTrue(events.getAllValues().stream().map(String::valueOf).noneMatch(event -> event.contains("40%")));
    }

    @Test
    void keepsAnUnresolvedLegacyCheckpointOutOfTheNewRun() {
        var oldKey = new Key(11, 2, SectionalFirstDraft.STRUCTURAL_RULE_VERSION, 1);
        var previous = new ArticleDraftResult("已完成的节", "", "生产延迟下降 40%。");
        checkpointRows.put(oldKey, previous);
        when(sectionEngine.execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(sectionResult("同一结论", "", "生产延迟下降 40%。"));
        when(sectionEngine.execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(assessment(List.of(new Issue(Code.UNSUPPORTED_CLAIM, 1, "没有生产数据"))));

        service.generateDraftByWebSocket("1", sectionalRequest());

        verify(sectionEngine, times(3)).execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any());
        verify(sectionEngine, times(2)).execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any());
        assertEquals(Map.of(oldKey, previous), checkpointRows);
        verifyNoInteractions(articleClient);
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToUser(eq("1"), events.capture());
        assertTrue(events.getAllValues().stream().map(String::valueOf).anyMatch(event -> event.contains("UNSUPPORTED_CLAIM")));
    }

    @Test
    void malformedContentReviewCannotPassTheCheckpoint() {
        when(sectionEngine.execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(sectionResult("节标题", "", "正文"));
        when(sectionEngine.execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(assessment(null));

        assertThrows(IllegalStateException.class, () -> service.generateDraft(sectionalRequest()));
        assertTrue(checkpointRows.isEmpty());
        verifyNoInteractions(articleClient);
    }

    @Test
    void replaysSectionGenerationAndVerbatimEvidenceReviewWithPublishedSource() throws Exception {
        HttpRetryFixture fixture;
        try (var input = getClass().getResourceAsStream("/writing/http-retry-source-fixture.json")) {
            fixture = JsonUtil.getObjectMapper().readValue(input, HttpRetryFixture.class);
        }
        when(writingPlans.requireConfirmedPlan(any(AgentSessionDO.class), anyInt())).thenReturn(fixture.plan());
        var issue = new Issue(Code.UNSUPPORTED_CLAIM, 1, "将自动重试限制收窄到代理");
        when(sectionEngine.execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(1);
            var section = context.getFirstDraftSection();
            var expected = fixture.sections().get(section.position() - 1);
            assertEquals(fixture.plan().outline().get(section.position() - 1), section.objective());
            if (section.position() == 2) {
                assertEquals(fixture.sections().get(0).claim(), section.previousSummary());
                if (context.getFirstDraftSectionRepair() == null) {
                    return sectionResult(expected.title(), "", fixture.rejectedClaim());
                }
                assertEquals(List.of(issue), context.getFirstDraftSectionRepair().issues());
            }
            return sectionResult(expected.title(), expected.claim(), expected.claim());
        });
        when(sectionEngine.execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(1);
            assertEquals(fixture.plan().materials(), context.getWritingPlan().materials());
            return assessment(context.getCurrentContent().equals(fixture.rejectedClaim()) ? List.of(issue) : List.of());
        });
        when(sectionEngine.execute(eq(summaryTask), any(ModelTaskContext.class), isNull(), any()))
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

        verify(sectionEngine, times(3)).execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any());
        assertEquals(2, checkpointRows.size());
        var saved = ArgumentCaptor.forClass(CreateDraftRequest.class);
        verify(articleClient).createDraft(saved.capture());
        String content = saved.getValue().getContent();
        assertEquals(generated.getContent(), content);
        assertEquals(2, saved.getValue().getSourcePlanVersion());
        var expectedContent = fixture.sections().stream()
                .map(section -> "## " + section.title() + "\n\n" + section.claim()).toList();
        assertEquals(String.join("\n\n", expectedContent), content);

        var evidenceTask = new DraftEvidenceReviewTask(new AgentModelProperties(), new ModelRequestFactory(),
                new PromptTemplateService(new PromptTemplateLoader()), new AgentMessageAssembler(), new ModelResponseParser());
        var assessments = IntStream.range(0, fixture.sections().size()).mapToObj(position -> {
            var source = fixture.evidence().get(position);
            return new ClaimAssessment(fixture.sections().get(position).claim(), SupportStatus.SUPPORTED,
                    "规范原文支持限定范围内的断言", List.of(new Quote(source.sourceId(), source.excerpt())));
        }).toList();
        when(sectionEngine.execute(eq(evidenceTask), any(ModelTaskContext.class))).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(1);
            assertEquals(content, context.getCurrentContent());
            assertEquals(fixture.evidence(), context.getReviewEvidence());
            return new AiInvocationResult<>(new DraftEvidenceReviewTask.Assessment(assessments), 1, 2, 3, "test");
        });
        var draft = DraftDetailDTO.builder().draftId(generated.getDraftId()).currentVersionNo(generated.getVersionNo())
                .title(generated.getTitle()).summary(generated.getSummary()).content(content).build();
        var report = new DraftEvidenceReview(sectionEngine, evidenceTask).review(draft, fixture.evidence());

        assertEquals(generated.getDraftId(), report.draftId());
        assertEquals(generated.getVersionNo(), report.baseVersionNo());
        assertTrue(report.evidenceFingerprint().matches("[0-9a-f]{64}"));
        assertEquals(2, report.findings().size());
        for (int position = 0; position < report.findings().size(); position++) {
            var finding = report.findings().get(position);
            var source = fixture.evidence().get(position);
            assertEquals(fixture.sections().get(position).claim(), content.substring(finding.startOffset(), finding.endOffset()));
            assertEquals(SupportStatus.SUPPORTED, finding.status());
            assertEquals(List.of(new EvidenceReference(source.sourceId(), source.version(), source.locator(), source.excerpt())),
                    finding.evidence());
        }
    }

    private record HttpRetryFixture(WritingPlan plan, List<Evidence> evidence, List<FixtureSection> sections,
                                    String rejectedClaim) {
    }

    private record FixtureSection(String title, String claim) {
    }

    private AiInvocationResult<Assessment> assessment(List<Issue> issues) {
        return new AiInvocationResult<>(new Assessment(issues), 0, 0, 0, "test");
    }

    @Test
    void cancellingASectionSkipsTheRestOfTheArticle() {
        when(sectionEngine.execute(eq(sectionTask), any(ModelTaskContext.class), isNull(), any())).thenAnswer(call -> {
            service.cancelDraftGenerationByWebSocket("1", sectionalRequest());
            return sectionResult("首节", "", "正文");
        });
        service.generateDraftByWebSocket("1", sectionalRequest());

        verify(sectionEngine, never()).execute(eq(summaryTask), any(ModelTaskContext.class), isNull(), any());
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

    private AiInvocationResult<ArticleDraftResult> sectionResult(String title, String summary, String content) {
        return new AiInvocationResult<>(new ArticleDraftResult(title, summary, content), 1, 2, 3, "test");
    }

    @Test
    void generateDraftByWebSocketShouldPublishErrorEventWhenStreamFails() {
        when(modelTaskGateway.generateDraft(any(ModelTaskContext.class), any(), any()))
                .thenThrow(new IllegalStateException("Stream failed"));

        GenerateDraftRequest request = new GenerateDraftRequest();
        request.setSessionId(11);
        request.setPlanVersion(2);
        service.generateDraftByWebSocket("1", request);

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToUser(org.mockito.ArgumentMatchers.eq("1"), payloadCaptor.capture());

        String lastPayload = String.valueOf(payloadCaptor.getAllValues().get(payloadCaptor.getAllValues().size() - 1));
        assertTrue(lastPayload.contains("\"type\":\"" + AgentStreamEventConstants.ARTIFACT_FAILED + "\""));
        assertTrue(lastPayload.contains("Stream failed"));
    }

    @Test
    void generateDraftShouldFailFastWhenArticleServiceReturnsEmptyPayload() {
        when(modelTaskGateway.generateDraft(any(ModelTaskContext.class), any(), any())).thenReturn(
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
        }).when(modelTaskGateway).generateDraft(any(ModelTaskContext.class), any(), any());

        GenerateDraftRequest request = new GenerateDraftRequest();
        request.setSessionId(11);
        request.setPlanVersion(2);

        Thread generationThread = new Thread(() -> service.generateDraftByWebSocket("1", request));
        generationThread.start();

        assertTrue(streamStarted.await(1, TimeUnit.SECONDS));
        service.cancelDraftGenerationByWebSocket("1", request);
        generationThread.join(1000);

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, atLeastOnce()).sendToUser(org.mockito.ArgumentMatchers.eq("1"), payloadCaptor.capture());

        List<String> allPayloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();
        assertTrue(allPayloads.stream().anyMatch(payload -> payload.contains("\"type\":\"" + AgentStreamEventConstants.ARTIFACT_STOPPED + "\"")));
        assertTrue(allPayloads.stream().noneMatch(payload -> payload.contains("\"type\":\"" + AgentStreamEventConstants.ARTIFACT_COMPLETED + "\"")));
        verify(articleClient, org.mockito.Mockito.never()).createDraft(any());
    }
}
