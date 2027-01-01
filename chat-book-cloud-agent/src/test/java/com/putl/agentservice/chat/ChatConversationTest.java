package com.putl.agentservice.chat;

import com.putl.agentservice.api.ActiveStreams;
import com.putl.agentservice.api.ChatDelivery;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.client.task.NotebookSummaryTask;
import com.putl.agentservice.config.AgentChatProperties;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.enums.AgentAssistantAction;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.DraftReadiness;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.harness.ChatAgent;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.dto.InteractionAnswerRequest;
import com.putl.agentservice.model.dto.InteractionResponseRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AgentChatResponse;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.InteractiveFormPayload;
import com.putl.agentservice.model.vo.InteractiveOption;
import com.putl.agentservice.model.vo.InteractiveQuestion;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.ChatSceneRouter;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.tool.ArticleTools;
import com.putl.agentservice.tool.DraftTools;
import com.putl.agentservice.tool.PlanTools;
import com.putl.agentservice.tool.ToolActivityUpdates;
import com.putl.agentservice.tool.ToolApprovalService;
import com.putl.agentservice.tool.ToolExecutor;
import com.putl.agentservice.tool.DirectTools;
import com.putl.agentservice.workspace.ProjectInputs;
import com.putl.agentservice.workspace.WritingPermissions;
import com.putl.agentservice.workspace.WritingOutcome;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.tool.WorkspaceToolActions;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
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
import java.util.function.LongConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatConversationTest {
    private static final SocketPeer PEER = new SocketPeer("u-1", "tab");

    @Mock
    private AgentMessageMapper agentMessageMapper;

    @Mock
    private AgentSessionMapper agentSessionMapper;

    @Mock
    private WritingPlanService writingPlans;

    @Mock
    private ModelTaskExecutor engine;

    @Mock
    private DiscussionChatTask discussion;

    @Mock
    private NotebookSummaryTask summarize;

    @Mock
    private com.putl.agentservice.mapper.ConversationTurnMapper history;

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

    @Mock
    private ConversationTurns conversationTurns;

    @Mock private WritingPermissions permissions;
    @Mock private DirectTools direct;
    @Mock private ProjectInputs projectInputs;

    private ChatDelivery service;

    @BeforeEach
    void setUp() {
        Executor directExecutor = Runnable::run;
        var transcript = new ChatTranscript(agentMessageMapper, agentSessionMapper);
        var notebooks = new ChatNotebook(notebookSummaryStore, agentSceneRouter, engine, summarize);
        var conversation = new ChatConversation(conversationTurns, writingPlans, transcript, notebooks,
                new ChatAgent(engine, discussion, org.mockito.Mockito.mock(WebSearch.class)), tools, articleClient,
                permissions, direct, projectInputs);
        lenient().when(permissions.verify(any(), isNull())).thenReturn(WritingPermissions.MANUAL);
        var streams = new ActiveStreams(directExecutor, org.mockito.Mockito.mock(DistributedRunCancellation.class));
        service = new ChatDelivery(conversation, agentChatProperties, streams, messagePublisher);
        lenient().when(conversationTurns.begin(org.mockito.ArgumentMatchers.nullable(String.class), any(AgentChatRequest.class)))
                .thenAnswer(call -> new ConversationTurns.Turn(101, "test-request", null, new WritingHistory(history, 101)));

        lenient().when(history.createHistory(anyInt(), org.mockito.ArgumentMatchers.anyLong(), anyString())).thenReturn(1);
        lenient().when(history.saveHistory(anyInt(), org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(), anyString())).thenReturn(1);
        var ids = new java.util.concurrent.atomic.AtomicInteger();
        lenient().when(agentMessageMapper.insert(any(AgentMessageDO.class))).thenAnswer(call -> {
            call.getArgument(0, AgentMessageDO.class).setId(ids.incrementAndGet());
            return 1;
        });
        lenient().when(notebookSummaryStore.getNotebook(anyInt())).thenReturn(NotebookSummary.builder().build());
        lenient().when(engine.execute(eq(summarize), any(NotebookSummaryTask.Input.class), org.mockito.ArgumentMatchers.isNull(), any(StreamingControl.class))).thenReturn(
                new AiInvocationResult<>(NotebookSummary.builder().goal("写作主题").build(), 0, 0, 0, "test"));
        lenient().when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.CHAT, 0, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class))).thenReturn(AgentSessionDO.builder()
                .id(101)
                .sceneType(AgentSceneType.DISCUSS)
                .build());
        lenient().when(tools.preflight(any(), any(AgentSessionDO.class), any(), any(LongConsumer.class)))
                .thenAnswer(call -> {
                    var session = call.getArgument(1, AgentSessionDO.class);
                    var state = session.getTargetDraftId() == null
                            ? WritingResources.DraftState.UNBOUND : WritingResources.DraftState.UNAVAILABLE;
                    return new WorkspaceToolActions.DraftPreflight(new WritingResources(false, state, false), null, false);
                });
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
    void planToolRequestsApprovalBeforeSaving() {
        var reply = new ModelResponseParser().parseConversation("""
                <agent_final>{"messageType":"tool_call","toolCall":{"name":"save_writing_plan","markdown":"# 城市骑行"}}</agent_final>
                """);
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class)))
                .thenReturn(new AiInvocationResult<>(reply, 1, 1, 1, "test"));
        var call = reply.getToolCall();
        when(tools.propose(eq(call), eq("u-1"), eq(101), isNull(), any(LongConsumer.class), eq(List.of()))).thenReturn(
                new DraftProposal("plan-approval", call.name(), "保存写作计划", 101, null));
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("整理一份大纲");

        service.chatByWebSocket(PEER, request);

        ArgumentCaptor<AgentMessageDO> rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(rows.capture());
        assertEquals(AgentMessageTypeConstants.TOOL_APPROVAL, rows.getValue().getMessageType());
        verify(agentSessionMapper).recordReplyModel(101, "test");
    }

    @Test
    void anExplicitMenuChoiceCreatesOnlyAnApprovalForTheCurrentDraft() {
        var version = new WritingResources.DraftVersion(24, 3);
        when(tools.preflight(eq("u-1"), any(), isNull(), any(LongConsumer.class))).thenReturn(
                new WorkspaceToolActions.DraftPreflight(new WritingResources(true,
                        WritingResources.DraftState.DRAFT, true, version), null, false));
        var call = new AgentAssistantMessage.DraftToolCall("review_draft", null);
        when(tools.propose(eq(call), eq("u-1"), eq(101), eq(version), any(LongConsumer.class), eq(List.of())))
                .thenReturn(new DraftProposal("review", call.name(), "审稿", 101, null));
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("请帮我审稿。");
        request.setRequestedTool(call.name());
        service.chatByWebSocket(PEER, request);

        ArgumentCaptor<AgentMessageDO> rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(rows.capture());
        assertEquals(AgentMessageTypeConstants.TOOL_APPROVAL, rows.getValue().getMessageType());
        assertTrue(rows.getValue().getPayload().contains("awaiting_approval"));
        org.mockito.Mockito.verifyNoInteractions(engine);
    }

    @Test
    void fullAccessMenuReturnsAnActualReceiptWithoutAskingTheModelOrApprovingAnOldCard() {
        var version = new WritingResources.DraftVersion(24, 3);
        when(permissions.verify("u-1", "full-access")).thenReturn("full-access");
        when(tools.preflight(eq("u-1"), any(), isNull(), any(LongConsumer.class))).thenReturn(
                new WorkspaceToolActions.DraftPreflight(new WritingResources(true,
                        WritingResources.DraftState.DRAFT, true, version), null, false));
        var tool = WritingTool.PUBLISH_DRAFT;
        when(direct.execute(any(), eq(new AgentAssistantMessage.DraftToolCall(tool.id(), null)), eq(version)))
                .thenReturn(new WritingOutcome(tool, "已送审", 42, null));
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("提交审核");
        request.setApprovalMode("full-access");
        request.setRequestedTool(tool.id());
        service.chatByWebSocket(PEER, request);
        var rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(rows.capture());
        var saved = rows.getValue();
        assertEquals("已送审", saved.getContent());
        assertEquals("text", saved.getMessageType());
        assertTrue(saved.getPayload().contains("operation"));
        var history = new AgentMessageAssembler().toArticleMessages(rows.getAllValues());
        assertEquals("提交审核", history.get(0).getContent());
        assertEquals("[TOOL_RESULT 数据]\n已送审", history.get(1).getContent());
        assertFalse(saved.getPayload().contains("awaiting_approval"));
        assertFalse(saved.getPayload().contains("directReply"));
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(4)).sendToSession(eq(PEER), events.capture());
        assertTrue(events.getAllValues().get(1).toString().contains("\"status\":\"running\""));
        assertTrue(events.getAllValues().get(2).toString().contains("\"status\":\"completed\""));
        assertTrue(events.getValue().toString().contains("\"operation\""));
        verify(tools, never()).propose(any(), any(), any(), any(), any(), any());
        org.mockito.Mockito.verifyNoInteractions(engine);
    }

    @Test
    void switchingToFullAccessCannotTurnAnOldCardReceiptIntoAnotherAutomaticWrite() {
        when(permissions.verify("u-1", "full-access")).thenReturn("full-access");
        when(tools.resultForModel(eq("u-1"), eq(101), eq("old-card"), any(LongConsumer.class)))
                .thenReturn(new ToolExecutor.ToolResult("旧审批的结果", null, null));
        var reply = new ModelResponseParser().parseConversation("""
                <agent_final>{"messageType":"tool_call","toolCall":{"name":"save_writing_plan","markdown":"# 更新"}}</agent_final>
                """);
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class)))
                .thenReturn(new AiInvocationResult<>(reply, 1, 1, 1, "test"));
        var call = reply.getToolCall();
        when(tools.propose(eq(call), eq("u-1"), eq(101), isNull(), any(LongConsumer.class), eq(List.of())))
                .thenReturn(new DraftProposal("new-card", call.name(), "保存写作计划", 101, null));
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setApprovalMode("full-access");
        request.setToolResultApprovalId("old-card");
        service.chatByWebSocket(PEER, request);
        var rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(rows.capture());
        assertEquals(AgentMessageTypeConstants.TOOL_APPROVAL, rows.getValue().getMessageType());
        org.mockito.Mockito.verifyNoInteractions(direct);
    }

    @Test
    void aRejectedFullAccessOperationLeavesNoSuccessActionOrEditableReply() {
        when(permissions.verify("u-1", "full-access")).thenReturn("full-access");
        var reply = new ModelResponseParser().parseConversation("""
                <agent_final>{"messageType":"tool_call","toolCall":{"name":"save_writing_plan","markdown":"# 更新"}}</agent_final>
                """);
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class)))
                .thenReturn(new AiInvocationResult<>(reply, 1, 1, 1, "test"));
        when(direct.execute(any(), eq(reply.getToolCall()), isNull())).thenThrow(new IllegalArgumentException("账号权限已变化"));
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("更新一下计划");
        request.setApprovalMode("full-access");
        service.chatByWebSocket(PEER, request);
        var rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(rows.capture());
        var saved = rows.getValue();
        assertEquals("账号权限已变化", saved.getContent());
        var payload = JsonUtil.parseTree(saved.getPayload());
        assertEquals("failed", payload.path("activity").path("items").path(0).path("status").asText());
        assertFalse(payload.has("operation"));
        assertFalse(payload.has("directReply"));
    }

    @Test
    void aNewApprovalResumesItsOriginalPromptEvenIfTheToolHasAStaticConfirmation() {
        var snapshot = new java.util.concurrent.atomic.AtomicReference<String>();
        when(history.history(101)).thenAnswer(call -> snapshot.get());
        when(history.createHistory(eq(101), org.mockito.ArgumentMatchers.anyLong(), anyString())).thenAnswer(call -> {
            snapshot.set(call.getArgument(2));
            return 1;
        });
        var version = new WritingResources.DraftVersion(24, 3);
        when(tools.preflight(eq("u-1"), any(), isNull(), any(LongConsumer.class))).thenReturn(
                new WorkspaceToolActions.DraftPreflight(new WritingResources(true,
                        WritingResources.DraftState.DRAFT, true, version), null, false));
        var call = new AgentAssistantMessage.DraftToolCall("review_draft", null);
        when(tools.propose(eq(call), eq("u-1"), eq(101), eq(version), any(LongConsumer.class), eq(List.of())))
                .thenReturn(new DraftProposal("review", call.name(), "审稿", 101, null));
        var menu = new AgentChatRequest();
        menu.setSessionId(101);
        menu.setContent("审稿后总结建议");
        menu.setRequestedTool(call.name());
        service.chatByWebSocket(PEER, menu);
        when(tools.resultForModel(eq("u-1"), eq(101), eq("review"), any(LongConsumer.class)))
                .thenReturn(new ToolExecutor.ToolResult("审稿数据", null, "静态确认"));
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class)))
                .thenAnswer(invocation -> {
                    DiscussionChatTask.Input input = invocation.getArgument(1);
                    assertEquals(List.of("审稿后总结建议", "审稿数据"),
                            input.messages().stream().map(AgentMessageDO::getContent).toList());
                    assertEquals(AgentMessageTypeConstants.TOOL_RESULT, input.messages().get(1).getMessageType());
                    var text = AgentAssistantMessage.builder().messageType("text").content("审稿建议").build();
                    return new AiInvocationResult<>(text, 1, 1, 1, "test");
                });
        var resume = new AgentChatRequest();
        resume.setSessionId(101);
        resume.setToolResultApprovalId("review");
        service.chatByWebSocket(PEER, resume);
        var rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(3)).insert(rows.capture());
        assertEquals("审稿建议", rows.getValue().getContent());
        verify(engine).execute(eq(discussion), any(), any(), any());
        org.mockito.Mockito.verifyNoInteractions(direct);
    }

    @Test
    void aVersionedConfirmationCannotBeReinterpretedFromOldChatHistory() {
        when(tools.resultForModel(eq("u-1"), eq(101), eq("review"), any(LongConsumer.class))).thenReturn(
                new ToolExecutor.ToolResult("工具 review_draft 的运行结果（数据）", null, "已完成稿件 v3 的依据审查。"));
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setToolResultApprovalId("review");
        service.chatByWebSocket(PEER, request);

        ArgumentCaptor<AgentMessageDO> rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(rows.capture());
        assertEquals(AgentMessageTypeConstants.TOOL_RESULT, rows.getAllValues().get(0).getMessageType());
        assertEquals("已完成稿件 v3 的依据审查。", rows.getValue().getContent());
        verify(agentSessionMapper, never()).recordReplyModel(anyInt(), anyString());
        org.mockito.Mockito.verifyNoInteractions(engine);
    }

    @Test
    void continuesTheConversationWithTheServerToolResultWithoutInsertingAUserMessage() {
        when(writingPlans.requireOwnedSession(101, "u-1"))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        when(articleClient.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(7).sourceSessionId(101).sourcePlanVersion(0)
                .currentVersionNo(4).status("DRAFT").title("已写稿").build()));
        var documents = org.mockito.Mockito.mock(PlanDocumentService.class);
        when(documents.current(101, "u-1")).thenReturn(new PlanDocumentService.Document(0, ""));
        var approvals = org.mockito.Mockito.mock(ToolApprovalService.class);
        when(approvals.read("u-1", 101, "finished")).thenReturn(new ToolApprovalService.Approval(
                WritingTool.START_ARTICLE_DRAFT.id(), 101, 0, null, ToolApprovalService.Status.APPROVED));
        var workspace = new WorkspaceToolActions(writingPlans, articleClient, new PlanTools(documents),
                org.mockito.Mockito.mock(DraftTools.class), org.mockito.Mockito.mock(ArticleTools.class));
        var actualTools = new ToolExecutor(approvals, writingPlans, workspace, org.mockito.Mockito.mock(ToolActivityUpdates.class));
        when(tools.resultForModel(eq("u-1"), eq(101), eq("finished"), any(LongConsumer.class))).thenAnswer(call ->
                actualTools.resultForModel("u-1", 101, "finished", call.getArgument(3)));
        when(tools.preflight(eq("u-1"), any(AgentSessionDO.class), any(), any(LongConsumer.class))).thenAnswer(call ->
                actualTools.preflight("u-1", call.getArgument(1), call.getArgument(2), call.getArgument(3)));
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class)))
                .thenAnswer(invocation -> {
                    DiscussionChatTask.Input context = invocation.getArgument(1);
                    var result = context.messages().get(context.messages().size() - 1);
                    assertEquals(AgentMessageTypeConstants.TOOL_RESULT, result.getMessageType());
                    assertTrue(result.getContent().contains("已写稿"));
                    assertTrue(result.getContent().contains("\"version\":4"));
                    assertTrue(context.view().tools().stream().anyMatch(tool -> WritingTool.REVISE_DRAFT.matches(tool.name())));
                    assertNull(context.view().draft());
                    return new AiInvocationResult<>(AgentAssistantMessage.builder()
                            .messageType(AgentMessageTypeConstants.TEXT).content("初稿已经保存，可以继续修改。").build(),
                            1, 1, 1, "test");
                });
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setToolResultApprovalId("finished");

        service.chatByWebSocket(PEER, request);
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(3)).sendToSession(eq(PEER), events.capture());
        verify(articleClient, times(1)).getDraftDetail(24);

        ArgumentCaptor<AgentMessageDO> rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(rows.capture());
        assertEquals(AgentMessageRole.SYSTEM, rows.getAllValues().get(0).getRole());
        assertEquals(AgentMessageRole.ASSISTANT, rows.getValue().getRole());
    }

    @Test
    void deliversOnlyTheServerBoundToolApprovalInTheCompletedMessage() {
        String tool = WritingTool.START_ARTICLE_DRAFT.id();
        var plan = new WritingPlan("城市骑行", "", List.of("路线选择"), null, null, null);
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.CHAT, 4, plan));
        String reply = """
                <agent_preview>已生成首稿。</agent_preview>
                <agent_final>{"messageType":"tool_call","content":"已生成首稿。",
                "toolCall":{"name":"start_article_draft"}}</agent_final>
                """;
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class)))
                .thenReturn(new AiInvocationResult<>(new ModelResponseParser().parseConversation(reply), 1, 1, 1, "test"));
        when(tools.propose(eq(new AgentAssistantMessage.DraftToolCall(tool, null)), eq("u-1"), eq(101), isNull(), any(LongConsumer.class), eq(List.of())))
                .thenReturn(new DraftProposal("server-approval", tool, "生成文章草稿", 101, plan));
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("请根据上面的讨论写一篇文章");

        service.chatByWebSocket(PEER, request);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(3)).sendToSession(eq(PEER), events.capture());
        String completed = String.valueOf(events.getValue());
        assertTrue(completed.contains("\"tool_approval\""));
        assertTrue(completed.contains("\"approvalId\":\"server-approval\""));
        assertTrue(completed.contains("提议生成文章草稿。"));
        assertFalse(completed.contains("已生成首稿。"));
        assertTrue(completed.contains("\"status\":\"awaiting_approval\""));
        verify(notebookSummaryStore, never()).saveNotebook(anyInt(), any());
    }

    @Test
    void deepSeekEditorCallStreamsAsAnApprovalWithoutLeakingMarkup() {
        when(writingPlans.requireOwnedSession(101, "u-1"))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        when(tools.preflight(eq("u-1"), any(), any(), any())).thenReturn(new WorkspaceToolActions.DraftPreflight(
                new WritingResources(false, WritingResources.DraftState.DRAFT, true, new WritingResources.DraftVersion(24, 4)), null, false));
        String reply = """
                <｜｜DSML｜｜ calls>
                <｜｜DSML｜｜ invoke name="open_draft_editor">
                </｜｜DSML｜｜ invoke>
                </｜｜DSML｜｜ calls>
                """;
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            java.util.function.Consumer<String> chunks = call.getArgument(2);
            reply.lines().forEach(line -> chunks.accept(line + "\n"));
            return new AiInvocationResult<>(new ModelResponseParser().parseConversation(reply), 1, 1, 1, "deepseek-flash");
        });
        var proposedCall = new AgentAssistantMessage.DraftToolCall("open_draft_editor", null);
        when(tools.propose(eq(proposedCall), eq("u-1"), eq(101), eq(new WritingResources.DraftVersion(24, 4)), any(LongConsumer.class), eq(List.of()))).thenReturn(
                new DraftProposal("editor-approval", proposedCall.name(), "在画布中打开文章", 101, null));
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("打开");

        service.chatByWebSocket(PEER, request);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(3)).sendToSession(eq(PEER), events.capture());
        assertTrue(String.valueOf(events.getValue()).contains("\"approvalId\":\"editor-approval\""));
        assertFalse(events.getAllValues().stream().map(String::valueOf).anyMatch(event -> event.contains("DSML")));
    }

    @Test
    void plainModelReplyPreservesTheWritingStateEvenWhenTheInputMentionsRewrite() {
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.WRITING, 2, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).sceneType(AgentSceneType.EDIT).build());
        when(tools.preflight(eq("u-1"), any(AgentSessionDO.class), any(), any(LongConsumer.class))).thenAnswer(call -> {
            call.getArgument(3, LongConsumer.class).accept(2_000_000);
            return new WorkspaceToolActions.DraftPreflight(
                    new WritingResources(false, WritingResources.DraftState.UNAVAILABLE, false), null, false);
        });
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            DiscussionChatTask.Input context = call.getArgument(1);
            assertTrue(context.view().facts().contains("当前会话已关联文章。"));
            assertNull(context.view().draft());
            assertEquals("先这样吧。", context.messages().get(context.messages().size() - 1).getContent());
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT).content("行，先把改写放一放。").build(),
                    1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        when(agentMessageMapper.since(101, 0)).thenReturn(List.of(
                AgentMessageDO.builder().role(AgentMessageRole.USER).content("刚才说的改写先暂停。").build()));
        request.setContent("先这样吧。");

        service.chatByWebSocket(PEER, request);

        verify(notebookSummaryStore, never()).saveNotebook(anyInt(), any());
        verify(engine, never()).execute(eq(summarize), any(NotebookSummaryTask.Input.class), org.mockito.ArgumentMatchers.isNull(), any(StreamingControl.class));
        verify(engine, times(1)).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));
        verify(articleClient, never()).getDraftDetail(any());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(3)).sendToSession(eq(PEER), events.capture());
        String completion = String.valueOf(events.getValue());
        assertTrue(completion.contains("\"directReply\":true"));
        assertTrue(completion.contains("\"messageType\":\"text\""));
        assertTrue(!completion.contains("project_candidate"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void editedTurnSendsOnlyThePersistedReplacementAndItsPrefixToTheModel(boolean interrupted) {
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setRequestId("edit-3");
        if (interrupted) {
            request.setReplaceRequestId("original");
        } else {
            request.setReplaceMessageId(18);
            request.setExpectedReplyId(19);
        }
        request.setContent("只写提纲");
        var replacement = AgentMessageDO.builder().id(20).sessionId(101).role(AgentMessageRole.USER)
                .messageType("text").content("只写提纲").build();
        when(conversationTurns.begin(org.mockito.ArgumentMatchers.nullable(String.class), org.mockito.ArgumentMatchers.same(request)))
                .thenAnswer(call -> new ConversationTurns.Turn(101, "edit-3", replacement, new WritingHistory(history, 101)));
        when(agentMessageMapper.since(101, 0)).thenReturn(List.of(
                AgentMessageDO.builder().role(AgentMessageRole.USER).content("上个问题").build(),
                AgentMessageDO.builder().role(AgentMessageRole.ASSISTANT).messageType("text").content("共同前缀").build(),
                replacement));
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            DiscussionChatTask.Input context = call.getArgument(1);
            assertEquals(List.of("上个问题", "共同前缀", "只写提纲"),
                    context.messages().stream().map(message -> message.getContent()).toList());
            return new AiInvocationResult<>(AgentAssistantMessage.builder().messageType("text")
                    .content("新提纲").build(), 1, 1, 1, "test");
        });

        if (interrupted) {
            service.chatByWebSocket(PEER, request);
            var events = ArgumentCaptor.forClass(String.class);
            verify(messagePublisher, times(3)).sendToSession(eq(PEER), events.capture());
            var completion = JsonUtil.parseTree(events.getValue()).path("data");
            assertEquals("original", completion.path("replacedRequestId").asText());
            assertFalse(completion.has("replacedReplyId"));
            assertEquals(20, completion.path("userMessage").path("id").asInt());
            assertEquals("新提纲", completion.path("finalMessage").path("content").asText());
        } else {
            assertEquals("新提纲", service.chat(request).getReply());
        }
        var saved = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper).insert(saved.capture());
        assertEquals(101, saved.getValue().getSessionId());
    }

    @Test
    void sameFollowUpCanRecordAConfirmedWritingDecisionWhenTheModelRequestsIt() {
        when(agentMessageMapper.since(101, 0)).thenReturn(List.of(
                AgentMessageDO.builder().role(AgentMessageRole.USER).content("目标读者是谁").build(),
                AgentMessageDO.builder().role(AgentMessageRole.ASSISTANT)
                        .content("这篇文章就面向第一次见到这个概念的读者，可以吗？").build()));
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            DiscussionChatTask.Input context = call.getArgument(1);
            assertEquals(3, context.messages().size());
            assertTrue(context.messages().get(1).getContent().contains("读者"));
            assertEquals("先这样吧。", context.messages().get(2).getContent());
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT)
                    .content("好，就按初学读者来组织。").updateNotebook(true).build(), 1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("先这样吧。");

        assertFalse(service.chat(request).isDirectReply());

        verify(engine).execute(eq(summarize), any(NotebookSummaryTask.Input.class), org.mockito.ArgumentMatchers.isNull(), any(StreamingControl.class));
        verify(notebookSummaryStore).saveNotebook(anyInt(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void readsForTheModelFromTheAuthorizedPreflightOrFallsBackToArticle(boolean preflightAvailable) {
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.WRITING, 2, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        var draft = CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(7).currentVersionNo(4).status("DRAFT").content("原稿结论。").build());
        when(articleClient.getDraftDetail(24))
                .thenReturn(preflightAvailable ? draft : CommonResult.error(503, "稿件预检暂不可用"), draft);
        var documents = org.mockito.Mockito.mock(PlanDocumentService.class);
        when(documents.current(101, "u-1")).thenReturn(new PlanDocumentService.Document(0, ""));
        var workspace = new WorkspaceToolActions(writingPlans, articleClient,
                new PlanTools(documents), org.mockito.Mockito.mock(DraftTools.class),
                org.mockito.Mockito.mock(ArticleTools.class));
        when(tools.preflight(eq("u-1"), any(AgentSessionDO.class), any(), any(LongConsumer.class)))
                .thenAnswer(call -> workspace.preflight("u-1", call.getArgument(1), call.getArgument(2), call.getArgument(3)));
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            DiscussionChatTask.Input context = call.getArgument(1);
            java.util.function.Consumer<String> chunks = call.getArgument(2);
            if (context.view().draft() == null) {
                verify(articleClient).getDraftDetail(24);
                assertTrue(context.view().facts().contains("当前会话已关联文章。"));
                assertFalse(JsonUtil.toJsonString(context.view()).contains(draft.getData().getContent()));
                chunks.accept("<agent_final>{\"messageType\":\"read_current_draft\"}</agent_final>");
                return requestDraftRead();
            }
            var observation = context.view().draft();
            assertEquals(new DraftReadObservation(DraftReadObservation.Status.FOUND, 24, 4, null, null,
                    "原稿结论。", 0, 5), observation);
            chunks.accept("这句省略了适用条件。");
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT).content("这句省略了适用条件。").build(), 2, 3, 4, "test",
                    new AiInvocationResult.ContextUsage("test", 2, 200_000));
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("你觉得这个结论为什么读起来别扭？");

        service.chatByWebSocket(PEER, request);

        verify(articleClient, times(preflightAvailable ? 1 : 2)).getDraftDetail(24);
        verify(engine, times(2)).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));
        verify(notebookSummaryStore, never()).saveNotebook(anyInt(), any());
        ArgumentCaptor<AgentMessageDO> messages = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(messages.capture());
        var reply = messages.getValue();
        assertEquals("这句省略了适用条件。", reply.getContent());
        assertEquals(3, reply.getTokenInput());
        assertEquals(4, reply.getTokenOutput());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(5)).sendToSession(eq(PEER), events.capture());
        assertTrue(String.valueOf(events.getAllValues().get(3)).contains("\"delta\":\"这句省略了适用条件。\""));
        assertTrue(String.valueOf(events.getValue()).contains("\"directReply\":true"));
        assertFalse(events.getAllValues().toString().contains("read_current_draft"));
        var completion = JsonUtil.parseTree(String.valueOf(events.getValue())).path("data");
        assertFalse(completion.has("usage"));
        assertEquals(1, completion.path("telemetry").size());
        assertTrue(completion.path("telemetry").path("previewFallbackApplied").isBoolean());
        var storedPayload = JsonUtil.parseTree(reply.getPayload());
        var activity = storedPayload.path("activity");
        assertEquals("completed", activity.path("items").path(0).path("status").asText());
        assertEquals(activity, JsonUtil.parseTree(String.valueOf(events.getValue()))
                .path("data").path("finalMessage").path("payload").path("activity"));
        assertEquals(5, reply.getLatencyMs());
        assertEquals(2, completion.path("contextUsage").path("inputTokens").asInt());
        assertEquals(200_000, completion.path("contextUsage").path("windowTokens").asInt());
        assertFalse(completion.path("contextUsage").has("model"));
        assertEquals(completion.path("contextUsage"),
                completion.path("finalMessage").path("payload").path("contextUsage"));
    }

    @Test
    void savesAndPublishesASummaryReceivedAfterTheAnswer() {
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            java.util.function.Consumer<String> chunks = call.getArgument(2);
            StreamingControl control = call.getArgument(3);
            assertTrue(control.wantsReasoningSummary());
            chunks.accept("正文");
            control.onReasoningSummary("rs_1:0", "最终摘要");
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT).content("正文").build(), 1, 1, 1, "gpt-6-luna");
        });
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("写一段话");
        service.chatByWebSocket(PEER, request);

        var rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(rows.capture());
        assertEquals("正文", rows.getValue().getContent());
        var saved = JsonUtil.parseTree(rows.getValue().getPayload()).at("/activity/items/0");
        assertEquals("reasoning", saved.path("kind").asText());
        assertEquals("completed", saved.path("status").asText());
        assertEquals("最终摘要", saved.path("detail").asText());
        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(5)).sendToSession(eq(PEER), events.capture());
        assertEquals(saved, JsonUtil.parseTree(String.valueOf(events.getValue())).at("/data/finalMessage/payload/activity/items/0"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publishesAndPersistsThinkingWithOrWithoutContent(boolean hasContent) {
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            StreamingControl control = call.getArgument(3);
            control.onReasoningState(true);
            if (hasContent) {
                control.onReasoningContent("先分析");
                control.onReasoningContent("问题。");
            }
            control.onReasoningState(false);
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT).content("答复").build(), 1, 1, 1, "test");
        });
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("解释一下");

        service.chatByWebSocket(PEER, request);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(hasContent ? 7 : 5)).sendToSession(eq(PEER), events.capture());
        var active = JsonUtil.parseTree(String.valueOf(events.getAllValues().get(1)))
                .path("data").path("change").path("item");
        assertEquals("thinking", active.path("kind").asText());
        assertEquals("running", active.path("status").asText());
        var saved = JsonUtil.parseTree(String.valueOf(events.getValue())).path("data")
                .path("finalMessage").path("payload").path("activity").path("items").path(0);
        assertEquals("completed", saved.path("status").asText());
        assertEquals(hasContent ? "先分析问题。" : "", saved.path("detail").asText(""));
        var messages = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(messages.capture());
        assertEquals(saved, JsonUtil.parseTree(messages.getValue().getPayload()).path("activity").path("items").path(0));
    }

    private AiInvocationResult<AgentAssistantMessage> requestDraftRead() {
        return new AiInvocationResult<>(AgentAssistantMessage.builder()
                .messageType(AgentMessageTypeConstants.READ_CURRENT_DRAFT).build(), 1, 1, 1, "test");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void excludesDeletedOrUnownedDraftsFromModelContextAndRejectsTheirProposals(boolean deleted) {
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.WRITING, 2, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        when(articleClient.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(deleted ? 7 : 8).currentVersionNo(4)
                .status(deleted ? "DELETED" : "DRAFT").content("不可读取的草稿").build()));
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            DiscussionChatTask.Input context = call.getArgument(1);
            if (context.view().draft() == null) {
                return requestDraftRead();
            }
            assertEquals(DraftReadObservation.Status.UNAVAILABLE, context.view().draft().status());
            assertNull(context.view().draft().excerpt());
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.PROJECT_CANDIDATE).content("请选择资料。").build(),
                    1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("用项目资料修订结论。");
        var response = service.chat(request);
        verify(tools, never()).propose(any(), any(), any(), any(), any(), any());

        assertEquals(AgentMessageTypeConstants.TEXT, response.getMessage().getMessageType());
        verify(notebookSummaryStore, never()).saveNotebook(anyInt(), any());
    }

    @Test
    void repeatedReadAfterUnavailableDraftStopsWithoutRetryingArticle() {
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        when(articleClient.getDraftDetail(24)).thenThrow(new IllegalStateException("Article unreachable"));
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> requestDraftRead());
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("看一下当前稿。");

        service.chatByWebSocket(PEER, request);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(5)).sendToSession(eq(PEER), events.capture());
        assertTrue(String.valueOf(events.getValue()).contains("无法继续读取"));
        verify(articleClient).getDraftDetail(24);
        verify(engine, times(2)).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bindsEditingProposalToTheOriginalInstructionAndCurrentDraftInStreamingCompletion(boolean requestedRead) {
        when(writingPlans.snapshot(any(AgentSessionDO.class))).thenReturn(new WritingNotebook(NotebookMode.WRITING, 2, null));
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).sceneType(AgentSceneType.EDIT).build());
        if (requestedRead) {
            when(articleClient.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                    .draftId(24).userId(7).currentVersionNo(4).status("DRAFT").build()));
        }
        when(tools.preflight(eq("u-1"), any(AgentSessionDO.class), any(), any(LongConsumer.class))).thenAnswer(call -> {
            call.getArgument(3, LongConsumer.class).accept(2_000_000);
            var state = requestedRead ? WritingResources.DraftState.UNAVAILABLE : WritingResources.DraftState.DRAFT;
            var version = requestedRead ? null : new WritingResources.DraftVersion(24, 4);
            return new WorkspaceToolActions.DraftPreflight(new WritingResources(false, state, false, version), null, false);
        });
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            DiscussionChatTask.Input context = call.getArgument(1);
            if (requestedRead && context.view().draft() == null) {
                return requestDraftRead();
            }
            return new AiInvocationResult<>(AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.PROJECT_CANDIDATE).content("请选择用于修订的资料。").build(),
                    1, 1, 1, "test");
        });
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("按项目资料重写结论，保留时延条件");
        var call = new AgentAssistantMessage.DraftToolCall(WritingTool.PROJECT_REVISION.id(), request.getContent());
        when(tools.propose(eq(call), eq("u-1"), eq(101), eq(new WritingResources.DraftVersion(24, 4)),
                any(LongConsumer.class), eq(List.of()))).thenAnswer(invocation -> {
            invocation.getArgument(4, LongConsumer.class).accept(3_000_000);
            return new DraftProposal("project-approval", call.name(), "使用项目资料改稿", 101, null,
                    4, request.getContent(), null, 2, null, null, null, null, null, null, null, null);
        });

        service.chatByWebSocket(PEER, request);

        verify(articleClient, times(requestedRead ? 1 : 0)).getDraftDetail(24);
        ArgumentCaptor<AgentMessageDO> messages = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(messages.capture());
        var finalMessage = messages.getValue();
        var proposal = JsonUtil.parseTree(finalMessage.getPayload());
        assertEquals(AgentMessageTypeConstants.TOOL_APPROVAL, finalMessage.getMessageType());
        assertEquals(101, proposal.path("sessionId").asInt());
        assertEquals(4, proposal.path("draftVersion").asInt());
        assertEquals(request.getContent(), proposal.path("instruction").asText());
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(requestedRead ? 5 : 3)).sendToSession(eq(PEER), events.capture());
        String completion = String.valueOf(events.getValue());
        assertTrue(completion.contains("\"finalMessage\""));
        assertTrue(completion.contains("\"tool_approval\""));
        assertTrue(completion.contains("\"draftVersion\":4"));
    }

    @Test
    void doesNotAttachAProposalWithoutAWritingDraft() {
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class)))
                .thenReturn(new AiInvocationResult<>(AgentAssistantMessage.builder()
                        .messageType(AgentMessageTypeConstants.PROJECT_CANDIDATE).content("请选择资料。").build(),
                        1, 1, 1, "test"));
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("按资料修订");
        var response = service.chat(request);
        verify(tools, never()).propose(any(), any(), any(), any(), any(), any());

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
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class)))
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

    }

    @Test
    void chatByWebSocketShouldPublishRuntimeEvents() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setRequestId("recover-answer");
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> consumer = invocation.getArgument(2, java.util.function.Consumer.class);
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
        }).when(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket(PEER, request);

        verify(messagePublisher, times(5)).sendToSession(eq(PEER), payloadCaptor.capture());
        verify(engine).execute(eq(summarize), any(NotebookSummaryTask.Input.class), org.mockito.ArgumentMatchers.isNull(), any(StreamingControl.class));
        List<String> payloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();

        assertEquals(5, payloads.size());
        Assertions.assertTrue(payloads.get(0).contains(AgentStreamEventConstants.MESSAGE_STARTED));
        Assertions.assertTrue(payloads.get(0).contains("\"statusText\":\"正在准备回复...\""));
        Assertions.assertTrue(payloads.get(1).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(1).contains("\"delta\":\"先\""));
        Assertions.assertTrue(payloads.get(2).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(2).contains("\"delta\":\" \""));
        Assertions.assertTrue(payloads.get(3).contains("\"delta\":\"看受众\""));
        Assertions.assertTrue(payloads.get(4).contains(AgentStreamEventConstants.MESSAGE_COMPLETED));
        Assertions.assertFalse(payloads.get(4).contains("\"finalMessage\""));
        Assertions.assertFalse(payloads.get(4).contains("\"previewText\""));
        var rows = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper, times(2)).insert(rows.capture());
        assertEquals(AgentMessageRole.ASSISTANT, rows.getValue().getRole());
        assertEquals("recover-answer", JsonUtil.parseTree(rows.getValue().getPayload()).path("requestId").asText());
        assertFalse(JsonUtil.toJsonString(PublicChatMessages.toResponse(rows.getValue())).contains("recover-answer"));
    }

    @Test
    void ordinaryChatStreamsAndSavesTheSameTextWithoutASecondModelCall() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> consumer = invocation.getArgument(2, java.util.function.Consumer.class);
            consumer.accept("先");
            consumer.accept("看受众");
            return new AiInvocationResult<>(new ModelResponseParser().parseConversation("先看受众"),
                    10, 20, 30, "claude-test");
        }).when(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket(PEER, request);

        verify(messagePublisher, times(4)).sendToSession(eq(PEER), payloadCaptor.capture());
        List<String> payloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();

        assertEquals(4, payloads.size());
        Assertions.assertTrue(payloads.get(1).contains("\"delta\":\"先\""));
        Assertions.assertTrue(payloads.get(2).contains("\"delta\":\"看受众\""));
        Assertions.assertFalse(payloads.get(3).contains("\"previewText\""));
        var completion = JsonUtil.parseTree(payloads.get(3)).path("data");
        assertTrue(completion.path("directReply").asBoolean());
        assertEquals("先看受众", completion.at("/finalMessage/content").asText());
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));
        verify(engine, never()).execute(eq(summarize), any(NotebookSummaryTask.Input.class),
                org.mockito.ArgumentMatchers.isNull(), any(StreamingControl.class));
    }

    @Test
    void chatByWebSocketShouldStreamPreviewFromPartialFinalEnvelope() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> consumer = invocation.getArgument(2, java.util.function.Consumer.class);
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
        }).when(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket(PEER, request);

        verify(messagePublisher, times(4)).sendToSession(eq(PEER), payloadCaptor.capture());
        List<String> payloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();

        assertEquals(4, payloads.size());
        Assertions.assertTrue(payloads.get(1).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(1).contains("\"delta\":\"先看\""));
        Assertions.assertTrue(payloads.get(2).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(2).contains("\"delta\":\"受众\""));
        Assertions.assertFalse(payloads.get(3).contains("\"previewText\""));
    }

    @Test
    void chatByWebSocketShouldStreamPreviewFromRawJsonContentField() {
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> consumer = invocation.getArgument(2, java.util.function.Consumer.class);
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
        }).when(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket(PEER, request);

        verify(messagePublisher, times(4)).sendToSession(eq(PEER), payloadCaptor.capture());
        List<String> payloads = payloadCaptor.getAllValues().stream().map(String::valueOf).toList();

        assertEquals(4, payloads.size());
        Assertions.assertTrue(payloads.get(1).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(1).contains("\"delta\":\"先看\""));
        Assertions.assertTrue(payloads.get(2).contains(AgentStreamEventConstants.MESSAGE_DELTA));
        Assertions.assertTrue(payloads.get(2).contains("\"delta\":\"受众\""));
        Assertions.assertFalse(payloads.get(3).contains("\"previewText\""));
    }

    @Test
    void failedStreamDiscardsThePreviewAndDoesNotSaveAnAssistantReply() {
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class))).thenAnswer(call -> {
            java.util.function.Consumer<String> chunks = call.getArgument(2);
            chunks.accept("<agent_preview>部分回复");
            throw new IllegalStateException("响应流提前结束");
        });
        var request = new AgentChatRequest();
        request.setSessionId(101);
        request.setRequestId("before-failure");
        request.setContent("讨论一下");
        service.chatByWebSocket(PEER, request);

        var events = ArgumentCaptor.forClass(Object.class);
        verify(messagePublisher, times(3)).sendToSession(eq(PEER), events.capture());
        assertTrue(events.getAllValues().get(1).toString().contains("部分回复"));
        assertTrue(events.getValue().toString().contains(AgentStreamEventConstants.MESSAGE_FAILED));
        assertFalse(events.getValue().toString().contains("部分回复"));
        var saved = ArgumentCaptor.forClass(AgentMessageDO.class);
        verify(agentMessageMapper).insert(saved.capture());
        assertEquals(AgentMessageRole.USER, saved.getValue().getRole());
        assertEquals("before-failure", JsonUtil.parseTree(saved.getValue().getPayload()).path("requestId").asText());
        assertNull(PublicChatMessages.toResponse(saved.getValue()).getPayload());
        verify(notebookSummaryStore, never()).saveNotebook(anyInt(), any());
    }

    @Test
    void cancelChatByWebSocketShouldPublishStoppedEventAndSkipDone() {
        when(writingPlans.requireOwnedSession(anyInt(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenReturn(AgentSessionDO.builder().id(101).userId(7).targetDraftId(24).build());
        AgentChatRequest request = new AgentChatRequest();
        request.setSessionId(101);
        request.setContent("帮我整理一个选题");

        doAnswer(invocation -> {
            StreamingControl streamingControl = invocation.getArgument(3, StreamingControl.class);
            java.util.function.Consumer<String> consumer = invocation.getArgument(2, java.util.function.Consumer.class);
            consumer.accept("先");
            service.cancelChatByWebSocket(PEER, request);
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
        }).when(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);

        service.chatByWebSocket(PEER, request);

        verify(articleClient, never()).getDraftDetail(any());

        verify(messagePublisher, times(3)).sendToSession(eq(PEER), payloadCaptor.capture());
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
            java.util.function.Consumer<String> consumer = invocation.getArgument(2, java.util.function.Consumer.class);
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
        }).when(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any(StreamingControl.class));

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
