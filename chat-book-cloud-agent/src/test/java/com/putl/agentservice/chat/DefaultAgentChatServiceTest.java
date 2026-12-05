package com.putl.agentservice.chat;

import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.tool.ToolExecutor;
import com.putl.agentservice.tool.ToolRegistry;
import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.runtime.WritingAgentRuntime;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentChatProperties;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.enums.AgentAssistantAction;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.DraftReadiness;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.model.dto.UpdateWritingPlanRequest;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.dto.InteractionAnswerRequest;
import com.putl.agentservice.model.dto.InteractionResponseRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.AgentChatResponse;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.InteractiveFormPayload;
import com.putl.agentservice.model.vo.InteractiveOption;
import com.putl.agentservice.model.vo.InteractiveQuestion;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.chat.ConversationWindow;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultAgentChatServiceTest {

    @Mock
    private AgentMessageMapper agentMessageMapper;

    @Mock
    private WritingPlanService writingPlans;

    @Mock
    private ModelTaskGateway modelTaskGateway;

    @Mock
    private ConversationWindow agentConversationWindowService;

    @Mock
    private NotebookSummaryStore notebookSummaryStore;

    @Mock
    private ChatSceneRouter agentSceneRouter;

    @Mock
    private ArticleClient articleClient;

    @Mock
    private AgentChatProperties agentChatProperties;

    @Mock
    private MessagePublisher messagePublisher;

    @Mock
    private ToolExecutor tools;

    private DefaultAgentChatService service;

    @BeforeEach
    void setUp() {
        Executor directExecutor = Runnable::run;
        service = new DefaultAgentChatService(
                agentMessageMapper,
                writingPlans,
                new WritingAgentRuntime(agentSceneRouter, modelTaskGateway,
                        org.mockito.Mockito.mock(com.putl.agentservice.runtime.DraftRewriteLoop.class)),
                agentConversationWindowService,
                notebookSummaryStore,
                articleClient,
                agentChatProperties,
                new ChatStreamRegistry(),
                messagePublisher,
                tools,
                directExecutor);

        when(agentConversationWindowService.getRecentMessages(anyInt())).thenReturn(new ArrayList<AgentMessageDO>());
        when(agentConversationWindowService.appendMessage(anyInt(), anyList(), any(AgentMessageDO.class))).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            List<AgentMessageDO> existingWindow = (List<AgentMessageDO>) invocation.getArgument(1);
            List<AgentMessageDO> current = new ArrayList<>(existingWindow);
            current.add(invocation.getArgument(2, AgentMessageDO.class));
            return current;
        });
        lenient().when(notebookSummaryStore.getNotebook(anyInt())).thenReturn(NotebookSummary.builder().build());
        lenient().when(modelTaskGateway.summarizeNotebook(any(ModelTaskContext.class))).thenReturn(
                new AiInvocationResult<>(NotebookSummary.builder().goal("写作主题").build(), 0, 0, 0, "test"));
        lenient().when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.CHAT, 0, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class))).thenReturn(AgentSessionDO.builder()
                .id(101)
                .sceneType(AgentSceneType.DISCUSS)
                .build());
        lenient().when(agentSceneRouter.chatState(any(), any(NotebookSummary.class), anyBoolean())).thenReturn(SceneDecision.builder()
                .currentScene(AgentSceneType.DISCUSS)
                .nextScene(AgentSceneType.DRAFT)
                .switchReason("route")
                .assistantAction(AgentAssistantAction.SUGGEST_DRAFT)
                .draftReadiness(DraftReadiness.READY)
                .build());
        lenient().when(agentSceneRouter.applyDecision(any(NotebookSummary.class), any(SceneDecision.class), anyBoolean()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(agentSceneRouter.finalizeDecision(any(SceneDecision.class), any(NotebookSummary.class), anyBoolean()))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void bindsFirstDraftProposalToTheCurrentPlanWithoutConfirmingIt() {
        var plan = new WritingPlan("城市骑行", "", List.of("准备路线"), null, null, null);
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.CHAT, 4, plan));
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            assertEquals(plan, context.getWritingPlan());
            String raw = "<agent_final>{\"messageType\":\"first_draft_proposal\","
                    + "\"planVersion\":99,\"sessionId\":99}</agent_final>";
            return new AiInvocationResult<>(new ModelResponseParser().parseConversation(raw), 1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("按这个大纲写首稿。");

        service.chatByWebSocket("u-1", request);

        verify(writingPlans, never()).confirm(any(), any());
        verify(writingPlans, never()).propose(any(), any());
        verify(articleClient, never()).getDraftDetail(any());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(2)).sendToUser(anyString(), events.capture());
        var finalMessage = JsonUtil.parseTree(String.valueOf(events.getValue())).path("data").path("finalMessage");
        assertEquals(AgentMessageTypeConstants.FIRST_DRAFT_PROPOSAL, finalMessage.path("messageType").asText());
        var payload = finalMessage.path("payload");
        if (payload.isTextual()) payload = JsonUtil.parseTree(payload.asText());
        assertEquals(101, payload.path("sessionId").asInt());
        assertEquals(4, payload.path("planVersion").asInt());
    }

    @Test
    void returnsTextWhenAFirstDraftProposalHasNoUsableOutline() {
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            assertNull(context.getWritingPlan());
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.FIRST_DRAFT_PROPOSAL).build(), 1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("直接写首稿。");

        assertEquals(AgentMessageTypeConstants.TEXT, service.chat(request).getMessage().getMessageType());

        verify(writingPlans, never()).confirm(any(), any());
    }

    @Test
    void createsAnUnconfirmedOutlineFromTheChatCompletion() {
        String modelOutput = """
                <agent_final>{"messageType":"article_outline","planProposal":
                {"goal":"通勤骑行","outline":["选路线","看天气"]}}</agent_final>
                """;
        var plan = new WritingPlan("通勤骑行", "", List.of("选路线", "看天气"), null, null, null);
        var saved = new WritingNotebook(NotebookMode.CHAT, 1, plan);
        when(writingPlans.snapshot(any(AgentSessionDO.class)))
                .thenReturn(new WritingNotebook(NotebookMode.CHAT, 0, null), saved);
        when(writingPlans.propose(any(AgentSessionDO.class), org.mockito.ArgumentMatchers.eq(plan))).thenReturn(saved);
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            assertTrue(context.isCanProposeOutline());
            assertEquals("帮我拟一份通勤骑行的大纲。", context.getMessages().get(0).getContent());
            java.util.function.Consumer<String> chunks = call.getArgument(1);
            chunks.accept(modelOutput);
            return new AiInvocationResult<>(new ModelResponseParser().parseConversation(modelOutput), 10, 20, 30, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我拟一份通勤骑行的大纲。");

        service.chatByWebSocket("u-1", request);

        verify(writingPlans).propose(any(AgentSessionDO.class), org.mockito.ArgumentMatchers.eq(plan));
        verify(writingPlans, never()).confirm(any(), any());
        verify(modelTaskGateway, never()).summarizeNotebook(any());
        verify(articleClient, never()).getDraftDetail(any());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(3)).sendToUser(anyString(), events.capture());
        var completion = JsonUtil.parseTree(String.valueOf(events.getValue())).path("data");
        var notebook = completion.path("writingNotebook");
        assertEquals("CHAT", notebook.path("mode").asText());
        assertEquals(1, notebook.path("planVersion").asInt());
        assertEquals("看天气", notebook.path("plan").path("outline").get(1).asText());
        assertFalse(events.getAllValues().toString().contains("article_outline"));
    }

    @Test
    void returnsTheNewerAuthorPlanWhenAConcurrentEditWins() {
        var plan = new WritingPlan("模型计划", "", List.of("模型章节"), null, null, null);
        var authorPlan = new WritingPlan("作者计划", "", List.of("作者章节"), null, null, null);
        var latest = new WritingNotebook(NotebookMode.CHAT, 2, authorPlan);
        when(writingPlans.snapshot(any(AgentSessionDO.class)))
                .thenReturn(new WritingNotebook(NotebookMode.CHAT, 1, null), latest);
        when(writingPlans.propose(any(AgentSessionDO.class), org.mockito.ArgumentMatchers.eq(plan))).thenReturn(latest);
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class)))
                .thenReturn(new AiInvocationResult<>(AgentAssistantMessage.builder()
                        .messageType(AgentMessageTypeConstants.ARTICLE_OUTLINE).planProposal(plan).build(), 1, 1, 1, "test"));
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("按刚才的讨论更新大纲。");

        var response = service.chat(request);

        assertEquals(latest, response.getWritingNotebook());
        assertTrue(response.getReply().contains("已有更新"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void skipsInvalidOrAlreadyConfirmedOutlineActions(boolean confirmed) {
        var plan = new WritingPlan("通勤骑行", "", confirmed ? List.of("选路线") : List.of(), null, null, null);
        when(writingPlans.snapshot(any(AgentSessionDO.class)))
                .thenReturn(new WritingNotebook(confirmed ? NotebookMode.WRITING : NotebookMode.CHAT, 1, null));
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class)))
                .thenReturn(new AiInvocationResult<>(AgentAssistantMessage.builder()
                        .messageType(AgentMessageTypeConstants.ARTICLE_OUTLINE).planProposal(plan).build(), 1, 1, 1, "test"));
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我生成大纲。");

        var response = service.chat(request);

        assertTrue(response.isDirectReply());
        verify(writingPlans, never()).propose(any(), any());
    }

    @Test
    void cancelsAnOutlineBeforeSavingIt() {
        var plan = new WritingPlan("通勤骑行", "", List.of("选路线"), null, null, null);
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我生成大纲。");
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            service.cancelChatByWebSocket("u-1", request);
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.ARTICLE_OUTLINE).planProposal(plan).build(), 1, 1, 1, "test");
        });

        service.chatByWebSocket("u-1", request);

        verify(writingPlans, never()).propose(any(), any());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(2)).sendToUser(anyString(), events.capture());
        assertTrue(String.valueOf(events.getValue()).contains(AgentStreamEventConstants.MESSAGE_STOPPED));
    }

    @Test
    void deliversOnlyTheServerBoundToolApprovalInTheCompletedMessage() {
        String tool = ToolRegistry.START_ARTICLE_DRAFT;
        var plan = new WritingPlan("城市骑行", "", List.of("路线选择"), null, null, null);
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.CHAT, 4, plan));
        String reply = """
                <agent_preview>可以开始创作。</agent_preview>
                <agent_final>{"messageType":"tool_call","content":"可以开始创作。",
                "toolCall":{"name":"start_article_draft"}}</agent_final>
                """;
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class)))
                .thenReturn(new AiInvocationResult<>(new ModelResponseParser().parseConversation(reply), 1, 1, 1, "test"));
        when(tools.proposeDraft(tool, "u-1", 101, 4, plan))
                .thenReturn(new ToolExecutor.DraftProposal("server-approval", tool, "生成文章草稿", 101, plan));
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("请根据上面的讨论写一篇文章");

        service.chatByWebSocket("u-1", request);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(2)).sendToUser(anyString(), events.capture());
        String completed = String.valueOf(events.getValue());
        assertTrue(completed.contains("\"tool_approval\""));
        assertTrue(completed.contains("\"approvalId\":\"server-approval\""));
        verify(notebookSummaryStore, never()).saveNotebook(anyInt(), any());
    }

    @Test
    void plainModelReplyPreservesTheWritingStateEvenWhenTheInputMentionsRewrite() {
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.WRITING, 2, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).sceneType(AgentSceneType.EDIT).build());
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            assertTrue(context.isLinkedDraft());
            assertNull(context.getDraftReadObservation());
            assertEquals("先这样吧。", context.getMessages().get(context.getMessages().size() - 1).getContent());
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT).content("行，先把改写放一放。").build(),
                    1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        when(agentConversationWindowService.getRecentMessages(101)).thenReturn(List.of(
                AgentMessageDO.builder().role(AgentMessageRole.USER).content("刚才说的改写先暂停。").build()));
        request.setContent("先这样吧。");

        service.chatByWebSocket("u-1", request);

        verify(notebookSummaryStore, never()).saveNotebook(anyInt(), any());
        verify(modelTaskGateway, never()).summarizeNotebook(any());
        verify(modelTaskGateway, times(1)).chat(any(), any(), any());
        verify(articleClient, never()).getDraftDetail(any());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(3)).sendToUser(anyString(), events.capture());
        String completion = String.valueOf(events.getValue());
        assertTrue(completion.contains("\"directReply\":true"));
        assertTrue(completion.contains("\"messageType\":\"text\""));
        assertTrue(!completion.contains("project_candidate"));
        assertTelemetry(events.getValue(), 1, 0, 0);
    }

    @Test
    void sameFollowUpCanRecordAConfirmedWritingDecisionWhenTheModelRequestsIt() {
        when(agentConversationWindowService.getRecentMessages(101)).thenReturn(List.of(
                AgentMessageDO.builder().role(AgentMessageRole.ASSISTANT)
                        .content("这篇文章就面向第一次见到这个概念的读者，可以吗？").build()));
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            assertEquals(2, context.getMessages().size());
            assertTrue(context.getMessages().get(0).getContent().contains("读者"));
            assertEquals("先这样吧。", context.getMessages().get(1).getContent());
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT)
                    .content("好，就按初学读者来组织。").updateNotebook(true).build(), 1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("先这样吧。");

        assertFalse(service.chat(request).isDirectReply());

        verify(modelTaskGateway).summarizeNotebook(any());
        verify(notebookSummaryStore).saveNotebook(anyInt(), any());
    }

    @Test
    void consultsTheCurrentDraftWhenAskedForAnOpinionWithoutRunningWritingActions() {
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.WRITING, 2, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        when(articleClient.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(7).currentVersionNo(4).content("原稿结论。").build()));
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            java.util.function.Consumer<String> chunks = call.getArgument(1);
            if (context.getDraftReadObservation() == null) {
                verify(articleClient, never()).getDraftDetail(any());
                assertTrue(context.isLinkedDraft());
                assertNull(context.getCurrentContent());
                chunks.accept("<agent_final>{\"messageType\":\"read_current_draft\"}</agent_final>");
                return requestDraftRead();
            }
            var observation = context.getDraftReadObservation();
            assertEquals(new DraftReadObservation(DraftReadObservation.Status.FOUND, 24, 4, null, null,
                    "原稿结论。", 0, 5), observation);
            chunks.accept("这句省略了适用条件。");
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT).content("这句省略了适用条件。").build(), 2, 3, 4, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("你觉得这个结论为什么读起来别扭？");

        service.chatByWebSocket("u-1", request);

        verify(articleClient, times(1)).getDraftDetail(24);
        verify(modelTaskGateway, times(2)).chat(any(), any(), any());
        verify(notebookSummaryStore, never()).saveNotebook(anyInt(), any());
        ArgumentCaptor<AgentMessageDO> messages = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(messages.capture());
        var reply = messages.getValue();
        assertEquals("这句省略了适用条件。", reply.getContent());
        assertEquals(3, reply.getTokenInput());
        assertEquals(4, reply.getTokenOutput());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(3)).sendToUser(anyString(), events.capture());
        assertTrue(String.valueOf(events.getAllValues().get(1)).contains("\"delta\":\"这句省略了适用条件。\""));
        assertTrue(String.valueOf(events.getValue()).contains("\"directReply\":true"));
        assertFalse(events.getAllValues().toString().contains("read_current_draft"));
        assertTelemetry(events.getValue(), 2, 0, 1);
        var usage = JsonUtil.parseTree(String.valueOf(events.getValue())).path("data").path("usage");
        assertEquals(3, usage.path("tokenInput").asInt());
        assertEquals(4, usage.path("tokenOutput").asInt());
        assertEquals(5, usage.path("latencyMs").asInt());
    }

    private void assertTelemetry(Object event, int chatCalls, int summaryCalls, int readCalls) {
        var telemetry = JsonUtil.parseTree(String.valueOf(event)).path("data").path("telemetry");
        assertEquals(chatCalls, telemetry.path("chatModelCalls").asInt(-1));
        assertEquals(summaryCalls, telemetry.path("notebookSummaryCalls").asInt(-1));
        assertEquals(readCalls, telemetry.path("draftReadCalls").asInt(-1));
        var readLatency = telemetry.path("draftReadLatencyMs");
        long turnLatency = telemetry.path("turnLatencyMs").asLong(-1);
        assertTrue(turnLatency >= 0);
        if (readCalls == 0) {
            assertTrue(readLatency.isNull());
        } else {
            assertTrue(readLatency.isIntegralNumber());
            assertTrue(readLatency.asLong() >= 0 && readLatency.asLong() <= turnLatency);
        }
    }

    private AiInvocationResult<AgentAssistantMessage> requestDraftRead() {
        return new AiInvocationResult<>(AgentAssistantMessage.builder()
                .messageType(AgentMessageTypeConstants.READ_CURRENT_DRAFT).build(), 1, 1, 1, "test");
    }

    @Test
    void excludesAnUnownedDraftFromModelContextAndRejectsItsProposal() {
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.WRITING, 2, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        when(articleClient.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(8).currentVersionNo(4).content("其他作者的草稿").build()));
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            if (context.getDraftReadObservation() == null) {
                return requestDraftRead();
            }
            assertEquals(DraftReadObservation.Status.UNAVAILABLE, context.getDraftReadObservation().status());
            assertNull(context.getDraftReadObservation().excerpt());
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.PROJECT_CANDIDATE).content("请选择资料。").build(),
                    1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("用项目资料修订结论。");

        var response = service.chat(request);

        assertEquals(AgentMessageTypeConstants.TEXT, response.getMessage().getMessageType());
        verify(notebookSummaryStore, never()).saveNotebook(anyInt(), any());
    }

    @Test
    void repeatedReadAfterUnavailableDraftStopsWithoutRetryingArticle() {
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        when(articleClient.getDraftDetail(24)).thenThrow(new IllegalStateException("Article unreachable"));
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> requestDraftRead());
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("看一下当前稿。");

        service.chatByWebSocket("u-1", request);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(3)).sendToUser(anyString(), events.capture());
        assertTrue(String.valueOf(events.getValue()).contains("无法继续读取"));
        assertTelemetry(events.getValue(), 2, 0, 1);
        verify(articleClient).getDraftDetail(24);
        verify(modelTaskGateway, times(2)).chat(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bindsEditingProposalToTheOriginalInstructionAndCurrentDraftInStreamingCompletion(boolean requestedRead) {
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.WRITING, 2, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).sceneType(AgentSceneType.EDIT).build());
        when(articleClient.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(7).currentVersionNo(4).build()));
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            if (requestedRead && context.getDraftReadObservation() == null) {
                return requestDraftRead();
            }
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.PROJECT_CANDIDATE).content("请选择用于修订的资料。").build(),
                    1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("按项目资料重写结论，保留时延条件");

        service.chatByWebSocket("u-1", request);

        verify(articleClient, times(1)).getDraftDetail(24);
        ArgumentCaptor<AgentMessageDO> messages = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(messages.capture());
        var finalMessage = messages.getValue();
        var proposal = JsonUtil.parseTree(finalMessage.getPayload());
        assertEquals(AgentMessageTypeConstants.PROJECT_CANDIDATE, finalMessage.getMessageType());
        assertEquals(101, proposal.path("sessionId").asInt());
        assertEquals(24, proposal.path("draftId").asInt());
        assertEquals(4, proposal.path("baseVersionNo").asInt());
        assertEquals(request.getContent(), proposal.path("instruction").asText());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(2)).sendToUser(anyString(), events.capture());
        String completion = String.valueOf(events.getValue());
        assertTrue(completion.contains("\"finalMessage\""));
        assertTrue(completion.contains("\"project_candidate\""));
        assertTrue(completion.contains("\"baseVersionNo\":4"));
        assertTelemetry(events.getValue(), requestedRead ? 2 : 1, 0, 1);
    }

    @Test
    void doesNotAttachAProposalWithoutAWritingDraft() {
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class)))
                .thenReturn(new AiInvocationResult<>(AgentAssistantMessage.builder()
                        .messageType(AgentMessageTypeConstants.PROJECT_CANDIDATE).content("请选择资料。").build(),
                        1, 1, 1, "test"));
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("按资料修订");

        var response = service.chat(request);

        assertEquals(AgentMessageTypeConstants.TEXT, response.getMessage().getMessageType());
    }

    @Test
    void chatShouldAcceptLegacyAnswersAndTurnUnexpectedFormIntoConversation() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setInteractionResponse(buildInteractionResponse());

        AiInvocationResult<AgentAssistantMessage> aiReply = new AiInvocationResult<>(
                AgentAssistantMessage.builder()
                        .messageType(AgentMessageTypeConstants.INTERACTIVE_FORM)
                        .content("我还需要确认最后一个重点")
                        .payload(InteractiveFormPayload.builder()
                                .formId("followup_form")
                                .title("补充一个细节")
                                .description("再确认最后一题")
                                .submitMode("batch")
                                .questions(List.of(
                                        InteractiveQuestion.builder()
                                                .id("depth")
                                                .label("希望解读深度到什么程度？")
                                                .type("single_choice")
                                                .required(true)
                                                .options(List.of(
                                                        InteractiveOption.builder().label("全面解读").value("全面解读").build()
                                                ))
                                                .build()
                                ))
                                .build())
                        .build(),
                12,
                34,
                56,
                "claude-test");
        when(modelTaskGateway.chat(any(ModelTaskContext.class), any(), any(StreamingControl.class)))
                .thenReturn(aiReply);

        AgentChatResponse response = service.chat(request);

        ArgumentCaptor<AgentMessageDO> captor = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(captor.capture());
        List<AgentMessageDO> savedMessages = captor.getAllValues();

        AgentMessageDO userMessage = savedMessages.get(0);
        assertEquals(AgentMessageRole.USER, userMessage.getRole());
        assertEquals(AgentMessageTypeConstants.TEXT, userMessage.getMessageType());
        assertTrue(userMessage.getContent().contains("[STRUCTURED_FORM_RESPONSE]"));
        assertTrue(userMessage.getContent().contains("目标读者"));
        assertTrue(userMessage.getPayload().contains("\"formId\":\"brief_form\""));

        AgentMessageDO assistantMessage = savedMessages.get(1);
        assertEquals(AgentMessageRole.ASSISTANT, assistantMessage.getRole());
        assertEquals(AgentMessageTypeConstants.TEXT, assistantMessage.getMessageType());
        assertTrue(assistantMessage.getContent().contains("希望解读深度到什么程度？"));

        assertEquals(AgentMessageTypeConstants.TEXT, response.getMessage().getMessageType());
        assertEquals(new WritingNotebook(NotebookMode.CHAT, 0, null), response.getWritingNotebook());
        assertEquals(AgentSceneType.DISCUSS, response.getCurrentScene());
        assertEquals(AgentSceneType.DRAFT, response.getNextScene());
        assertEquals(DraftReadiness.READY, response.getDraftReadiness());

        verify(writingPlans, org.mockito.Mockito.never()).save(any(), any());
        when(agentConversationWindowService.getRecentMessages(101)).thenReturn(savedMessages);
        NotebookSummary outline = NotebookSummary.builder().goal("写作主题").outline(List.of("开篇案例", "核心观点")).build();
        when(modelTaskGateway.summarizeNotebook(any(ModelTaskContext.class)))
                .thenReturn(new AiInvocationResult<>(outline, 0, 0, 0, "test"));
        WritingPlan plan = WritingPlan.fromNotebook(outline);
        UpdateWritingPlanRequest expected = new UpdateWritingPlanRequest(101, 0, plan);
        WritingNotebook generated = new WritingNotebook(NotebookMode.CHAT, 1, plan);
        when(writingPlans.save(expected, "u-1")).thenReturn(generated);

        assertEquals(generated, service.generatePlan(101, 0, null, "u-1"));
        verify(writingPlans).save(expected, "u-1");
    }

    @Test
    void chatByWebSocketShouldPublishRuntimeEvents() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> consumer = invocation.getArgument(1, java.util.function.Consumer.class);
            consumer.accept("<agent_preview>先");
            consumer.accept(" ");
            consumer.accept("看受众</agent_pre");
            consumer.accept("view><agent_final>{\"messageType\":\"text\",\"content\":\"先 看受众\",\"payload\":null}</agent_final>");
            return new AiInvocationResult<>(
                    AgentAssistantMessage.builder()
                            .messageType(AgentMessageTypeConstants.TEXT)
                            .content("先 看受众")
                            .updateNotebook(true)
                            .build(),
                    10,
                    20,
                    30,
                    "claude-test");
        }).when(modelTaskGateway).chat(any(ModelTaskContext.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket("u-1", request);

        verify(messagePublisher, times(5)).sendToUser(anyString(), payloadCaptor.capture());
        verify(modelTaskGateway).summarizeNotebook(any());
        assertTelemetry(payloadCaptor.getValue(), 1, 1, 0);
        List<String> payloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();

        assertEquals(5, payloads.size());
        Assertions.assertTrue(payloads.get(0).contains(AgentStreamEventConstants.MESSAGE_STARTED));
        Assertions.assertTrue(payloads.get(0).contains("\"statusText\":\"正在思考...\""));
        Assertions.assertTrue(payloads.get(1).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(1).contains("\"delta\":\"先\""));
        Assertions.assertTrue(payloads.get(2).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(2).contains("\"delta\":\" \""));
        Assertions.assertTrue(payloads.get(3).contains("\"delta\":\"看受众\""));
        Assertions.assertTrue(payloads.get(4).contains(AgentStreamEventConstants.MESSAGE_COMPLETED));
        Assertions.assertFalse(payloads.get(4).contains("\"finalMessage\""));
        Assertions.assertFalse(payloads.get(4).contains("\"previewText\""));
        Assertions.assertTrue(payloads.get(4).contains("\"previewMode\":\"tagged_preview\""));
    }

    @Test
    void chatByWebSocketShouldStreamRawTextWhenEnvelopeIsMissing() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> consumer = invocation.getArgument(1, java.util.function.Consumer.class);
            consumer.accept("先");
            consumer.accept("看受众");
            return new AiInvocationResult<>(
                    AgentAssistantMessage.builder()
                            .messageType(AgentMessageTypeConstants.TEXT)
                            .content("先看受众")
                            .build(),
                    10,
                    20,
                    30,
                    "claude-test");
        }).when(modelTaskGateway).chat(any(ModelTaskContext.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket("u-1", request);

        verify(messagePublisher, times(4)).sendToUser(anyString(), payloadCaptor.capture());
        List<String> payloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();

        assertEquals(4, payloads.size());
        Assertions.assertTrue(payloads.get(1).contains("\"delta\":\"先\""));
        Assertions.assertTrue(payloads.get(2).contains("\"delta\":\"看受众\""));
        Assertions.assertFalse(payloads.get(3).contains("\"previewText\""));
        Assertions.assertTrue(payloads.get(3).contains("\"previewMode\":\"raw_text\""));
    }

    @Test
    void chatByWebSocketShouldStreamPreviewFromPartialFinalEnvelope() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> consumer = invocation.getArgument(1, java.util.function.Consumer.class);
            consumer.accept("<agent_final>{\"messageType\":\"text\",\"content\":\"先看");
            consumer.accept("受众\",\"payload\":null}</agent_final>");
            return new AiInvocationResult<>(
                    AgentAssistantMessage.builder()
                            .messageType(AgentMessageTypeConstants.TEXT)
                            .content("先看受众")
                            .build(),
                    10,
                    20,
                    30,
                    "claude-test");
        }).when(modelTaskGateway).chat(any(ModelTaskContext.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket("u-1", request);

        verify(messagePublisher, times(4)).sendToUser(anyString(), payloadCaptor.capture());
        List<String> payloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();

        assertEquals(4, payloads.size());
        Assertions.assertTrue(payloads.get(1).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(1).contains("\"delta\":\"先看\""));
        Assertions.assertTrue(payloads.get(2).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(2).contains("\"delta\":\"受众\""));
        Assertions.assertFalse(payloads.get(3).contains("\"previewText\""));
        Assertions.assertTrue(payloads.get(3).contains("\"previewMode\":\"final_content\""));
    }

    @Test
    void chatByWebSocketShouldStreamPreviewFromRawJsonContentField() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> consumer = invocation.getArgument(1, java.util.function.Consumer.class);
            consumer.accept("{\"messageType\":\"text\",\"content\":\"先看");
            consumer.accept("受众\",\"payload\":null}");
            return new AiInvocationResult<>(
                    AgentAssistantMessage.builder()
                            .messageType(AgentMessageTypeConstants.TEXT)
                            .content("先看受众")
                            .build(),
                    10,
                    20,
                    30,
                    "claude-test");
        }).when(modelTaskGateway).chat(any(ModelTaskContext.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket("u-1", request);

        verify(messagePublisher, times(4)).sendToUser(anyString(), payloadCaptor.capture());
        List<String> payloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();

        assertEquals(4, payloads.size());
        Assertions.assertTrue(payloads.get(1).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(1).contains("\"delta\":\"先看\""));
        Assertions.assertTrue(payloads.get(2).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(2).contains("\"delta\":\"受众\""));
        Assertions.assertFalse(payloads.get(3).contains("\"previewText\""));
        Assertions.assertTrue(payloads.get(3).contains("\"previewMode\":\"json_content\""));
    }

    @Test
    void cancelChatByWebSocketShouldPublishStoppedEventAndSkipDone() {
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            StreamingControl streamingControl = invocation.getArgument(2, StreamingControl.class);
            java.util.function.Consumer<String> consumer = invocation.getArgument(1, java.util.function.Consumer.class);
            consumer.accept("先");
            service.cancelChatByWebSocket("u-1", request);
            if (streamingControl.isCancelled()) {
                return requestDraftRead();
            }
            return new AiInvocationResult<>(
                    AgentAssistantMessage.builder()
                            .messageType(AgentMessageTypeConstants.TEXT)
                            .content("先看受众")
                            .build(),
                    10,
                    20,
                    30,
                    "claude-test");
        }).when(modelTaskGateway).chat(any(ModelTaskContext.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket("u-1", request);

        verify(articleClient, never()).getDraftDetail(any());

        verify(messagePublisher, times(3)).sendToUser(anyString(), payloadCaptor.capture());
        List<String> payloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();

        assertEquals(3, payloads.size());
        Assertions.assertTrue(payloads.get(0).contains(AgentStreamEventConstants.MESSAGE_STARTED));
        Assertions.assertTrue(payloads.get(1).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(2).contains(AgentStreamEventConstants.MESSAGE_STOPPED));
        Assertions.assertTrue(payloads.stream().noneMatch(payload -> payload.contains(AgentStreamEventConstants.MESSAGE_COMPLETED)));
    }

    @Test
    void chatShouldFallbackToPreviewWhenFinalTextIsShorterThanPreview() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> consumer = invocation.getArgument(1, java.util.function.Consumer.class);
            consumer.accept("<agent_preview>先看受众</agent_preview>");
            return new AiInvocationResult<>(
                    AgentAssistantMessage.builder()
                            .messageType(AgentMessageTypeConstants.TEXT)
                            .content("先看")
                            .build(),
                    10,
                    20,
                    30,
                    "claude-test");
        }).when(modelTaskGateway).chat(any(ModelTaskContext.class), any(), any(StreamingControl.class));

        AgentChatResponse response = service.chat(request);

        ArgumentCaptor<AgentMessageDO> captor = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(captor.capture());
        List<AgentMessageDO> savedMessages = captor.getAllValues();
        AgentMessageDO assistantMessage = savedMessages.get(1);

        assertEquals("先看受众", assistantMessage.getContent());
        assertEquals("先看受众", response.getReply());
    }

    private InteractionResponseRequest buildInteractionResponse() {
        InteractionAnswerRequest audience = new InteractionAnswerRequest();
        audience.setQuestionId("audience");
        audience.setQuestionLabel("目标读者");
        audience.setQuestionType("single_choice");
        audience.setValue("Java 开发者");

        InteractionAnswerRequest format = new InteractionAnswerRequest();
        format.setQuestionId("format");
        format.setQuestionLabel("内容形式");
        format.setQuestionType("single_choice");
        format.setValue("技术博客文章");

        InteractionResponseRequest response = new InteractionResponseRequest();
        response.setFormId("brief_form");
        response.setTitle("补充基础信息");
        response.setDescription("回答后我会继续完善文章建议");
        response.setAnswers(List.of(audience, format));
        return response;
    }
}
