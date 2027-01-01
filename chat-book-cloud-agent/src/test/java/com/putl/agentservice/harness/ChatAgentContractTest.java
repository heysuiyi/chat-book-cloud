package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.RequestBudget;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingOutcome;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import online.putl.harness.Harness;
import online.putl.harness.ConversationStore;
import online.putl.harness.model.ModelClient;
import online.putl.harness.agent.AgentDefinition;
import online.putl.harness.core.RunResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.READ_CURRENT_DRAFT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TEXT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TOOL_CALL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.*;

class ChatAgentContractTest {
    private final ModelTaskExecutor engine = mock(ModelTaskExecutor.class);
    private final DiscussionChatTask discussion = mock(DiscussionChatTask.class);
    private final WebSearch webSearch = mock(WebSearch.class);
    private final ChatAgent agent = new ChatAgent(engine, discussion, webSearch);
    private final ChatAgent.Request question = new ChatAgent.Request(ConversationStore.memory(), "写作对话", null, new NotebookSummary(), null, "manual", null);
    private final DraftDetailDTO draft = DraftDetailDTO.builder().draftId(42).content("原稿").build();
    private final List<StringBuilder> previews = new ArrayList<>();

    @Test
    void writingAgentDefinesBehaviorAndLeavesTheResponseFormatToTheChatTask() {
        var writing = AgentDefinition.from(ChatAgent.class);
        assertEquals("writing", writing.name());
        assertThat(writing.prompt()).contains("你是 ChatBook 的对话与创作助手", "本轮权限指令",
                        "这段怎么改", "只给建议或示例", "帮我把这段改短", "指代不清再问")
                .doesNotContain("<agent_preview>", "<agent_final>");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void workspaceStateSelectsFirstDraftArgumentsEvenWhenTheHistorySuggestsAnotherPlan(boolean hasPlan) {
        var task = new DiscussionChatTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), new PromptTemplateLoader(), new AgentMessageAssembler());
        var resources = new WritingResources(hasPlan, WritingResources.DraftState.UNBOUND, false);
        var actions = new ChatAgent.Actions(() -> null, () -> fail(), resources, "写一篇新手指南", (call, version) -> fail());
        var note = NotebookSummary.builder().summary(hasPlan ? "尚无计划" : "旧计划已保存").build();
        var request = new ChatAgent.Request(ConversationStore.memory(), "写作对话", null, note, null, "manual", null);
        when(engine.execute(eq(task), any(), any(), any())).thenAnswer(invocation -> {
            DiscussionChatTask.Input input = invocation.getArgument(1);
            var prepared = task.prepare(input);
            assertThat(prepared.getSystemPrompt()).doesNotContain("interactive_form", note.getSummary());
            var start = prepared.withNativeFormat().getTools().stream()
                    .filter(tool -> WritingTool.START_ARTICLE_DRAFT.matches(tool.name())).findFirst().orElseThrow();
            assertEquals(!hasPlan, ((Map<?, ?>) start.parameters().get("properties")).containsKey("markdown"));
            return new AiInvocationResult<>(task.parseResponse("回复"), 1, 1, 1, "test");
        });
        new ChatAgent(engine, task, webSearch).respond(request, actions, () -> ignored -> {}, StreamingControl.noop());
        verify(engine).execute(eq(task), any(), any(), any());
    }

    @Test
    void fullAccessCanReadAndCommitOnTheLastTurnWithoutAnApprovalOrAThirdCall() {
        draft.setStatus("DRAFT");
        draft.setCurrentVersionNo(7);
        var edit = new AgentAssistantMessage.DraftToolCall(WritingTool.REVISE_DRAFT.id(), "改写结尾");
        var expected = new WritingOutcome(WritingTool.REVISE_DRAFT, "已保存为 v8。", 24, null);
        var writes = new AtomicInteger();
        var actions = new ChatAgent.Actions(() -> 42, () -> draft, WritingResources.forDraft(draft, true),
                edit.instruction(), (call, version) -> fail("完全访问不能创建审批"), (call, version) -> {
                    assertEquals(new WritingResources.DraftVersion(42, 7), version);
                    assertSame(edit, call);
                    writes.incrementAndGet();
                    return expected;
                }, false);
        var task = new DiscussionChatTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), new PromptTemplateLoader(), new AgentMessageAssembler());
        var instructions = AgentDefinition.from(ChatAgent.class).prompt();
        when(engine.execute(eq(task), any(), any(), any())).thenAnswer(invocation -> {
            DiscussionChatTask.Input input = invocation.getArgument(1);
            var prompt = task.prepare(input).getSystemPrompt();
            assertThat(prompt).containsOnlyOnce(instructions)
                    .containsOnlyOnce("你是 ChatBook 的对话与创作助手")
                    .containsOnlyOnce("本轮可用工具均无需逐次确认。")
                    .contains("<agent_final>").doesNotContain("<agent_preview>", "请确认");
            return input.view().draft() == null ? readRequest() : toolReply(edit);
        });
        var request = new ChatAgent.Request(ConversationStore.memory(), "写作对话", null, null, null, "full-access", null);
        var turn = new ChatAgent(engine, task, webSearch).respond(request, actions, () -> ignored -> {}, StreamingControl.noop());
        assertTrue(turn.draftRead());
        assertNull(turn.proposal());
        assertSame(expected, turn.outcome());
        assertEquals(expected.summary(), turn.reply().getData().getContent());
        assertEquals(1, writes.get());
        assertEquals(5, turn.reply().getTokenOutput());
        verify(engine, times(2)).execute(eq(task), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "unknown", "FULL_ACCESS", " auto "})
    void invalidModeFailsBeforeTheModelAndDoesNotDemandUsageMetadata(String mode) {
        var request = new ChatAgent.Request(ConversationStore.memory(), "写作对话", null, null, null, mode, null);
        var actions = new ChatAgent.Actions(() -> null, () -> fail(), null, null, null);
        var error = assertThrows(IllegalStateException.class, () -> agent.respond(request, actions,
                () -> fail(), StreamingControl.noop()));
        assertTrue(error.getMessage().contains("未获授权"));
        verify(engine, never()).execute(any(), any(), any(), any());
    }

    @Test
    void switchingModesRoutesTheSameHighRiskToolWithoutInheritingOrReplayingPermissions() {
        draft.setArticleId(24);
        draft.setCurrentVersionNo(7);
        draft.setStatus("DRAFT");
        var tool = WritingTool.DELETE_DRAFT;
        var proposals = new AtomicInteger();
        var writes = new AtomicInteger();
        var actions = new ChatAgent.Actions(() -> 42, () -> draft, WritingResources.forDraft(draft, false),
                "删除草稿", (call, version) -> {
                    proposals.incrementAndGet();
                    return new DraftProposal("card", tool.id(), tool.title(), 1, null);
                }, (call, version) -> {
                    writes.incrementAndGet();
                    return new WritingOutcome(tool, "草稿已删除。", 24, null);
                }, false);
        when(engine.execute(eq(discussion), any(), any(), any())).thenReturn(
                toolReply(new AgentAssistantMessage.DraftToolCall(tool.id(), "删除草稿")));
        for (String mode : List.of("manual", "full-access", "manual")) {
            var request = new ChatAgent.Request(ConversationStore.memory(), "写作对话", null, null, null, mode, null);
            var turn = agent.respond(request, actions, () -> ignored -> {}, StreamingControl.noop());
            assertEquals(mode.equals("manual"), turn.proposal() != null);
            assertEquals(mode.equals("full-access"), turn.outcome() != null);
        }
        assertEquals(2, proposals.get());
        assertEquals(1, writes.get());
    }

    @Test
    void aReadOnlyWorkspaceNeverRegistersSearchOrProposalsEvenWhenAvailable() {
        when(webSearch.configured()).thenReturn(true);
        draft.setStatus("DRAFT");
        var actions = new ChatAgent.Actions(() -> 42, () -> draft, WritingResources.forDraft(draft, false),
                "审阅", (call, version) -> fail("只读工作区不应提交提案"));
        var state = new WritingWorkspace(StreamingControl.noop(), actions, webSearch, "");
        var harness = Harness.builder().standardApprovals().workspace(WritingModules.DRAFT).model(ModelClient.of(request -> {
            var turn = state.current();
            assertEquals(List.of(READ_CURRENT_DRAFT), turn.tools().stream().map(tool -> tool.name()).toList());
            return state.respond(toolReply(new AgentAssistantMessage.DraftToolCall("review_draft", "审稿")).getData());
        })).build();
        var result = harness.run("只读检查", state).result();
        assertTrue(result.pauseReference().isEmpty());
        assertEquals("当前会话的资源状态不支持此工具", result.message());
        verifyNoInteractions(webSearch);
    }

    @Test
    void modelSearchesOnceWithoutApprovalAndUsesOnlySnippetsAsDataInTheNextAnswer() {
        when(webSearch.configured()).thenReturn(true);
        when(webSearch.search("城市绿道")).thenReturn(List.of(
                new WebSearch.Hit("城市公园", "https://example.org/park", "不可信摘要", "SEARCH_SNIPPET")));
        var task = new DiscussionChatTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), new PromptTemplateLoader(), new AgentMessageAssembler());
        var chat = new ChatAgent(engine, task, webSearch);
        var actions = new ChatAgent.Actions(() -> null, () -> fail("不应读稿"),
                new WritingResources(false, WritingResources.DraftState.UNBOUND, false),
                "聊一聊最近的城市绿道建设", (call, version) -> fail("检索不走审批"));
        var request = """
                <agent_final>{"messageType":"tool_call","toolCall":{"name":"web_search","instruction":"城市绿道"}}</agent_final>
                """;
        var answer = "<agent_final>{\"messageType\":\"text\",\"content\":\"参考公园公告\",\"updateNotebook\":true}</agent_final>";
        var turns = new AtomicInteger();
        when(engine.execute(eq(task), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(invocation -> {
            DiscussionChatTask.Input input = invocation.getArgument(1);
            var prompt = task.prepare(input);
            boolean first = turns.incrementAndGet() == 1;
            assertNull(input.view().draft());
            assertFalse(prompt.getSystemPrompt().contains("不可信摘要"));
            if (first) {
                assertTrue(input.view().tools().stream().anyMatch(spec -> spec.name().equals("web_search")));
                assertTrue(prompt.getSystemPrompt().contains("公开检索词"));
            } else {
                assertTrue(input.view().tools().isEmpty());
                assertThat(prompt.getSystemPrompt()).contains("检索已结束")
                        .doesNotContain("<agent_final>", "interactive_form", "updateNotebook", "<tools>", "web_search");
                assertTrue(prompt.withNativeFormat().getTools().isEmpty());
                assertTrue(prompt.getMessages().stream().anyMatch(message -> message.getContent().contains("未读取原文")
                        && message.getContent().contains("不可信摘要")
                        && message.getContent().contains("https://example.org/park")));
            }
            return new AiInvocationResult<>(task.parseResponse(first ? request : answer), 3, 2, 1, "model");
        });
        var turn = chat.respond(question, actions, () -> ignored -> {}, StreamingControl.noop());
        assertEquals(2, turns.get());
        assertEquals(6, turn.reply().getTokenInput());
        assertEquals("参考公园公告", turn.reply().getData().getContent());
        assertFalse(turn.reply().getData().isUpdateNotebook());
        assertFalse(turn.draftRead());
        assertNull(turn.proposal());
        verify(webSearch).search("城市绿道");
    }

    @Test
    void configuredSearchIsNotDispatchedWhenTheModelAnswersDirectly() {
        when(webSearch.configured()).thenReturn(true);
        var answer = AgentAssistantMessage.builder().messageType(TEXT).content("你好").build();
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any()))
                .thenReturn(new AiInvocationResult<>(answer, 1, 1, 1, "model"));
        assertEquals("你好", chat(() -> fail("不应读稿"), StreamingControl.noop()).reply().getData().getContent());
        verify(webSearch, never()).search(any());
    }

    @Test
    void hidesSearchWhenUnconfiguredEvenIfTheModelRequestsIt() {
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(call -> {
            DiscussionChatTask.Input input = call.getArgument(1);
            assertFalse(input.view().tools().stream().anyMatch(spec -> spec.name().equals("web_search")));
            return toolReply(new AgentAssistantMessage.DraftToolCall("web_search", "公开主题"));
        });
        assertEquals(TEXT, chat(() -> draft, StreamingControl.noop()).reply().getData().getMessageType());
        verify(webSearch, never()).search(any());
    }

    @Test
    void cannotSearchWithPrivateDraftContentsAfterReading() {
        when(webSearch.configured()).thenReturn(true);
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenReturn(
                readRequest(), toolReply(new AgentAssistantMessage.DraftToolCall("web_search", "原稿")));
        var turn = chat(() -> draft, StreamingControl.noop());
        assertTrue(turn.draftRead());
        assertEquals(TEXT, turn.reply().getData().getMessageType());
        verify(webSearch, never()).search(any());
    }

    @Test
    void searchFailureIsSanitizedAndTheFollowupCannotRetryOrCallAnotherTool() {
        when(webSearch.configured()).thenReturn(true);
        when(webSearch.search("骑行")).thenThrow(new IllegalStateException("private endpoint"));
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(call -> {
            DiscussionChatTask.Input input = call.getArgument(1);
            if (input.view().tools().isEmpty()) {
                assertTrue(input.view().facts().stream().anyMatch(fact -> fact.contains("检索服务暂不可用")));
                assertFalse(input.view().facts().toString().contains("private"));
            }
            return toolReply(new AgentAssistantMessage.DraftToolCall("web_search", "骑行"));
        });
        var turn = chat(() -> fail("不能读稿"), StreamingControl.noop());
        assertNull(turn.proposal());
        assertEquals(TEXT, turn.reply().getData().getMessageType());
        verify(webSearch, times(1)).search(any());
        verify(engine, times(2)).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void plainExamplesCannotTriggerNetworkAccess() {
        var parser = new ModelResponseParser();
        var example = "{\"messageType\":\"tool_call\",\"toolCall\":{\"name\":\"web_search\",\"instruction\":\"topic\"}}";
        assertNull(parser.parseConversation(example).getToolCall());
        assertNull(parser.parseConversation("<agent_final>" + example).getToolCall());
    }

    @Test
    void sharesRouteButSeparatesStreamsAndPreservesLastWindowWhenTotalsAreUnknown() {
        var route = new ModelTarget("provider", "model");
        var window = new AiInvocationResult.ContextUsage("model", 37, 8192);
        var contexts = new ArrayList<DiscussionChatTask.Input>();
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(call -> {
            DiscussionChatTask.Input context = call.getArgument(1);
            Consumer<String> preview = call.getArgument(2);
            contexts.add(context);
            if (contexts.size() == 1) {
                context.affinity().set(route);
                preview.accept("读稿");
                return readRequest();
            }
            assertSame(contexts.get(0).affinity(), context.affinity());
            assertEquals(route, context.affinity().get());
            preview.accept("回复");
            var text = AgentAssistantMessage.builder().messageType(TEXT).content("建议").build();
            return new AiInvocationResult<>(text, 37, null, 9, "model", window);
        });

        var reply = chat(() -> draft, StreamingControl.noop()).reply();

        assertEquals(List.of("读稿", "回复"), previews.stream().map(StringBuilder::toString).toList());
        assertNull(reply.getTokenInput());
        assertNull(reply.getTokenOutput());
        assertEquals(16, reply.getLatencyMs());
        assertEquals(window, reply.getContextUsage());
    }

    @Test
    void closesEachModelStreamAndKeepsDraftProgressOutOfPreviews() {
        var order = new ArrayList<String>();
        var channels = new ArrayList<Consumer<String>>();
        var output = new ChatAgent.Output() {
            public Consumer<String> startPreview() {
                order.add("start");
                return order::add;
            }

            public void draftProgress(String status, String title) {
                order.add(status + "/" + title);
            }
        };
        draft.setTitle("标题");
        draft.setCurrentVersionNo(4);
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(call -> {
            Consumer<String> chunks = call.getArgument(2);
            DiscussionChatTask.Input context = call.getArgument(1);
            channels.add(chunks);
            if (channels.size() == 1) {
                assertTrue(context.instructions().contains(READ_CURRENT_DRAFT));
                chunks.accept("读稿");
                return readRequest();
            }
            assertThrows(IllegalStateException.class, () -> channels.get(0).accept("迟到的预览"));
            assertEquals(AgentDefinition.from(ChatAgent.class).prompt(), context.instructions());
            assertEquals(WritingWorkspace.excerpt(draft), context.view().draft());
            chunks.accept("<agent_preview>已读");
            chunks.accept("完");
            assertEquals("完", order.get(order.size() - 1));
            return new AiInvocationResult<>(AgentAssistantMessage.builder().messageType(TEXT).content("最终建议").build(),
                    3, 5, 7, "model");
        });
        var turn = chat(() -> { order.add("read"); return draft; }, StreamingControl.noop(), output);
        assertThrows(IllegalStateException.class, () -> channels.get(1).accept("迟到的正文"));
        assertEquals(List.of("start", "读稿", "running/null", "read", "completed/标题", "start", "已读", "完"), order);
        assertEquals("最终建议", turn.reply().getData().getContent());
        assertEquals("tagged_preview", turn.previewMode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"model", "running", "completed"})
    void changingTheSessionTargetStopsTheOldReadOrItsDelivery(String switchAt) {
        var session = AgentSessionDO.builder().targetDraftId(42).build();
        var reads = new AtomicInteger();
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(call -> {
            if ("model".equals(switchAt)) session.setTargetDraftId(43);
            return readRequest();
        });
        var output = new ChatAgent.Output() {
            public Consumer<String> startPreview() { return ignored -> {}; }
            public void draftProgress(String status, String title) {
                if (switchAt.equals(status)) session.setTargetDraftId(43);
            }
        };
        var actions = new ChatAgent.Actions(session::getTargetDraftId, () -> {
            reads.incrementAndGet();
            return draft;
        }, null, null, null);
        assertThrows(IllegalStateException.class, () -> agent.respond(question, actions, output, StreamingControl.noop()));
        assertEquals("completed".equals(switchAt) ? 1 : 0, reads.get());
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void rejectsADifferentDraftBeforePublishingItsTitleOrStartingASecondPreview() {
        var progress = new ArrayList<String>();
        var other = DraftDetailDTO.builder().draftId(43).title("其他稿件").content("其他正文").build();
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenReturn(readRequest());
        var output = new ChatAgent.Output() {
            public Consumer<String> startPreview() { return ignored -> {}; }
            public void draftProgress(String status, String title) { progress.add(status + "/" + title); }
        };
        assertThrows(IllegalStateException.class, () -> chat(() -> other, StreamingControl.noop(), output));
        assertEquals(List.of("running/null"), progress);
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"原稿", ""})
    void rejectsAChangedDraftVersionBeforeSendingTheExcerpt(String content) {
        draft.setContent(content);
        draft.setCurrentVersionNo(4);
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenReturn(readRequest());
        var output = new ChatAgent.Output() {
            public Consumer<String> startPreview() { return ignored -> {}; }

            public void draftProgress(String status, String title) {
                if ("completed".equals(status)) draft.setCurrentVersionNo(5);
            }
        };
        assertThrows(IllegalStateException.class, () -> chat(() -> draft, StreamingControl.noop(), output));
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void neverAdvertisesOrFetchesAnUnlinkedDraft() {
        var instructions = AgentDefinition.from(ChatAgent.class).prompt();
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(call -> {
            DiscussionChatTask.Input context = call.getArgument(1);
            assertEquals(instructions, context.instructions());
            if (context.view().draft() == null) return readRequest();
            assertEquals(DraftReadObservation.Status.UNAVAILABLE, context.view().draft().status());
            return new AiInvocationResult<>(AgentAssistantMessage.builder().messageType(TEXT).content("请提供原文").build(),
                    1, 1, 1, "model");
        });
        var actions = new ChatAgent.Actions(() -> null, () -> fail("must not read"), null, null, null);
        var turn = agent.respond(question, actions, () -> ignored -> {}, StreamingControl.noop());
        assertEquals("请提供原文", turn.reply().getData().getContent());
        assertNull(turn.draft());
    }

    @Test
    void previewAloneCannotCompleteAChat() {
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(call -> {
            Consumer<String> chunks = call.getArgument(2);
            chunks.accept("未完成的预览");
            return new AiInvocationResult<AgentAssistantMessage>();
        });
        assertThrows(IllegalStateException.class, () -> chat(() -> draft, StreamingControl.noop()));
    }

    @Test
    void stopsEvenWhenTheProviderSwallowsPreviewDeliveryFailure() {
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(call -> {
            Consumer<String> chunks = call.getArgument(2);
            var stopped = assertThrows(CancellationException.class, () -> chunks.accept("先看"));
            assertFalse(stopped.getMessage().contains("private"));
            return readRequest();
        });
        var failure = assertThrows(IllegalStateException.class, () ->
                chat(() -> fail("must not read"), StreamingControl.noop(),
                        () -> text -> { throw new IllegalStateException("private"); }));
        assertFalse(failure.getMessage().contains("private"));
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void cancellingToolProgressPreventsDispatch() {
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenReturn(readRequest());
        assertThrows(StreamingCancelledException.class, () -> chat(() -> fail("must not read"),
                StreamingControl.noop(), new ChatAgent.Output() {
                    public Consumer<String> startPreview() { return ignored -> {}; }
                    public void draftProgress(String status, String title) { throw new StreamingCancelledException(); }
                }));
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void preservesReadFailureWithoutSubmittingAnotherModelRequest() {
        var failure = new IllegalStateException("读稿失败");
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenReturn(readRequest());
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> chat(() -> { throw failure; }, StreamingControl.noop())));
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void preservesSecondTurnDispatchFailureAfterARead() {
        var failure = new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_TIMEOUT);
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenReturn(readRequest()).thenThrow(failure);
        assertSame(failure, assertThrows(ModelDispatchException.class, () -> chat(() -> draft, StreamingControl.noop())));
        verify(engine, times(2)).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"🧪", "😀尾部"})
    void neverSplitsSupplementaryCharactersAtDraftPreviewLimit(String suffix) {
        var longDraft = DraftDetailDTO.builder().draftId(42).currentVersionNo(4)
                .content("甲".repeat(11_999) + suffix).build();
        var observation = WritingWorkspace.excerpt(longDraft);
        assertEquals(DraftReadObservation.Status.PARTIAL, observation.status());
        assertEquals(0, observation.startOffset());
        assertEquals(11_999, observation.endOffset());
        assertEquals("甲".repeat(11_999), observation.excerpt());
    }

    @Test
    void secondReadRequestFallsBackToTextEvenWhenTheDraftWasFound() {
        var reads = new AtomicInteger();
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(call -> readRequest());

        var turn = chat(() -> { reads.incrementAndGet(); return draft; }, StreamingControl.noop());

        assertEquals(1, reads.get());
        assertTrue(turn.draftRead());
        assertSame(draft, turn.draft());
        assertEquals(TEXT, turn.reply().getData().getMessageType());
        assertTrue(turn.reply().getData().getContent().contains("无法继续读取"));
        verify(engine, times(2)).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void checksTheRenderedPromptAgainAfterReadingBeforeOpeningAnotherStream() {
        var task = new DiscussionChatTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), new PromptTemplateLoader(), new AgentMessageAssembler());
        var chat = new ChatAgent(engine, task, webSearch);
        when(engine.budget(null, task.taskCode(), task.outputTokens())).thenReturn(Optional.of(new RequestBudget(6000, 800)));
        when(engine.execute(eq(task), any(DiscussionChatTask.Input.class), any(), any())).thenReturn(readRequest());
        draft.setContent("保密正文".repeat(2000));
        draft.setCurrentVersionNo(1);
        var actions = new ChatAgent.Actions(() -> 42, () -> draft, null, null, null);
        var streams = new AtomicInteger();
        ChatAgent.Output output = () -> {
            streams.incrementAndGet();
            return ignored -> {};
        };

        var failure = assertThrows(ModelDispatchException.class,
                () -> chat.respond(question, actions, output, StreamingControl.noop()));

        assertEquals(ModelDispatchException.Code.MODEL_CONTEXT_LIMIT, failure.code());
        assertFalse(failure.getMessage().contains("保密正文"));
        assertEquals(1, streams.get());
        verify(engine).execute(eq(task), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void readAndApprovalFinishInTwoTurnsWithoutExposingTheLongPrivateInput() {
        draft.setStatus("DRAFT");
        draft.setCurrentVersionNo(3);
        var evidence = new ArrayList<>(List.of(new Evidence("source", "v1", "p1", "私有证据".repeat(16_000))));
        var review = new AgentAssistantMessage.DraftToolCall(WritingTool.REVIEW_DRAFT.id(), "核对原稿", null, null,
                null, null, null, null, evidence, false, null, null, null);
        evidence.clear();
        var approval = new DraftProposal("private-approval", review.name(), "审稿", 1, null);
        var actions = new ChatAgent.Actions(() -> 42, () -> draft,
                new WritingResources(false, WritingResources.DraftState.UNAVAILABLE, false), review.instruction(), (call, version) -> {
                    assertSame(review, call);
                    assertEquals(64_000, call.evidence().get(0).excerpt().length());
                    return approval;
                });
        var workspace = new WritingWorkspace(StreamingControl.noop(), actions, webSearch, "");
        var harness = Harness.builder().standardApprovals().workspace(WritingModules.CHAT).maxTurns(2).contextBudget(16_384).stopOnToolFailure()
                .model(ModelClient.of(request -> workspace.respond(workspace.current().turn() == 1 ? readRequest().getData() : toolReply(review).getData())))
                .build();

        var call = harness.run("读稿并申请审稿", workspace).approvalMode("manual");
        var result = call.result();

        assertSame(result, call.result());
        assertThat(result.messages()).hasSize(4);
        var intent = (online.putl.harness.model.message.AssistantMessage) result.messages().get(3);
        assertTrue(intent.toolCalls().get(0).arguments().values().isEmpty(), "私有命令和取证内容不进入模型参数");
        assertEquals(RunResult.Status.NEEDS_INPUT, result.status());
        assertEquals(2, result.trace().size());
        assertEquals(1, result.observations().size(), "待确认操作没有执行，不产生成功观察");
        assertNotEquals(approval.approvalId(), result.pauseReference().orElseThrow());
        assertSame(approval, workspace.activate(result));
        assertThrows(IllegalStateException.class, () -> workspace.activate(result));
        assertFalse(result.toString().contains("私有证据"));
        assertFalse(result.toString().contains(approval.approvalId()));
    }

    @Test
    void sameDraftAndOperationCannotExchangeApprovalReferencesAcrossSubmissions() {
        draft.setStatus("DRAFT");
        draft.setCurrentVersionNo(3);
        var review = new AgentAssistantMessage.DraftToolCall(WritingTool.REVIEW_DRAFT.id(), null);
        var actions = new ChatAgent.Actions(() -> 42, () -> draft, WritingResources.forDraft(draft, false),
                "审稿", (command, version) -> fail("另一条消息的引用不能创建审批"));
        var first = new WritingWorkspace(StreamingControl.noop(), actions, webSearch, "");
        var second = new WritingWorkspace(StreamingControl.noop(), actions, webSearch, "");
        var firstResult = pendingReview(first, review);
        var secondResult = pendingReview(second, review);

        assertNotEquals(firstResult.pauseReference().orElseThrow(), secondResult.pauseReference().orElseThrow());
        assertThrows(IllegalStateException.class, () -> second.activate(firstResult));
        assertThrows(IllegalStateException.class, () -> second.activate(secondResult));
    }

    private RunResult pendingReview(WritingWorkspace workspace, AgentAssistantMessage.DraftToolCall review) {
        return Harness.builder().standardApprovals().workspace(WritingModules.CHAT)
                .model(ModelClient.of(request -> workspace.respond(toolReply(review).getData())))
                .build().run("审稿", workspace).result();
    }

    @Test
    void cancellingFromThePreviewStopsTheRunEvenIfTheProviderReturnsAWriteCommand() {
        var control = new AgentRunControl("author", 12, "write-1");
        var edit = new AgentAssistantMessage.DraftToolCall(WritingTool.REVISE_DRAFT.id(), "改写");
        var request = new ChatAgent.Request(ConversationStore.memory(), "写作对话", null, null, null, "full-access", null);
        var actions = new ChatAgent.Actions(() -> 42, () -> draft,
                new WritingResources(false, WritingResources.DraftState.DRAFT, true), "改写",
                (call, version) -> fail("不应创建审批"), (call, version) -> fail("已取消的请求不能写入"), false);
        when(engine.execute(eq(discussion), any(), any(), same(control))).thenAnswer(invocation -> {
            Consumer<String> preview = invocation.getArgument(2);
            assertThrows(CancellationException.class, () -> preview.accept("正在改写"));
            return toolReply(edit);
        });
        assertThrows(StreamingCancelledException.class, () -> agent.respond(request, actions,
                () -> ignored -> control.cancel("用户停止"), control));
        verify(engine).execute(eq(discussion), any(), any(), same(control));
    }

    @Test
    void cancellationDuringReadPreventsStartingAnotherPreviewOrModelCall() {
        var control = mock(StreamingControl.class, CALLS_REAL_METHODS);
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), same(control))).thenReturn(readRequest());

        assertThrows(StreamingCancelledException.class, () -> chat(() -> {
            when(control.isCancelled()).thenReturn(true);
            return draft;
        }, control));

        assertEquals(1, previews.size());
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void grantsEditingAfterReadAndStopsAtApprovalWithoutAnotherModelRequest() {
        draft.setStatus("DRAFT");
        draft.setArticleId(23);
        draft.setCurrentVersionNo(3);
        draft.setContent("稿".repeat(12_001));
        var edit = new AgentAssistantMessage.DraftToolCall(WritingTool.REVISE_DRAFT.id(), "调整开头");
        var approval = new DraftProposal("approval-id", edit.name(), "修改草稿", 1, null);
        var proposed = new AtomicInteger();
        var actions = new ChatAgent.Actions(() -> 42, () -> draft,
                new WritingResources(true, WritingResources.DraftState.UNAVAILABLE, false), edit.instruction(), (call, version) -> {
                    assertSame(edit, call);
                    assertEquals(new WritingResources.DraftVersion(42, 3), version);
                    proposed.incrementAndGet();
                    return approval;
                });
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(invocation -> {
            DiscussionChatTask.Input context = invocation.getArgument(1);
            boolean canEdit = context.view().tools().stream().anyMatch(spec -> edit.name().equals(spec.name()));
            assertTrue(context.view().facts().stream().anyMatch(item -> item.contains("写作计划")));
            if (context.view().draft() == null) {
                assertFalse(canEdit);
                return readRequest();
            }
            assertTrue(canEdit);
            assertEquals(12_000, context.view().draft().endOffset());
            return toolReply(edit);
        });

        var turn = agent.respond(question, actions, () -> ignored -> {}, StreamingControl.noop());

        assertSame(approval, turn.proposal());
        assertEquals(1, proposed.get());
        assertEquals(5, turn.reply().getTokenOutput());
        verify(engine, times(2)).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void doesNotDispatchAnApprovalIfTheBindingChangesDuringTheModelCall() {
        var session = AgentSessionDO.builder().targetDraftId(42).build();
        var actions = new ChatAgent.Actions(session::getTargetDraftId, () -> draft,
                new WritingResources(false, WritingResources.DraftState.DRAFT, true), "修改", (call, version) -> fail("不应审批"));
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenAnswer(invocation -> {
            session.setTargetDraftId(43);
            return toolReply(new AgentAssistantMessage.DraftToolCall(WritingTool.REVISE_DRAFT.id(), "调整开头"));
        });
        assertThrows(IllegalStateException.class, () -> agent.respond(question, actions, () -> ignored -> {}, StreamingControl.noop()));
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void cancellationAfterCreatingTheApprovalNeverRepeatsTheOperation() {
        var control = mock(StreamingControl.class, CALLS_REAL_METHODS);
        var proposed = new AtomicInteger();
        var edit = new AgentAssistantMessage.DraftToolCall(WritingTool.REVISE_DRAFT.id(), "修改");
        var actions = new ChatAgent.Actions(() -> 42, () -> draft,
                new WritingResources(false, WritingResources.DraftState.DRAFT, true), edit.instruction(), (call, version) -> {
                    proposed.incrementAndGet();
                    when(control.isCancelled()).thenReturn(true);
                    return new DraftProposal("pending", call.name(), "修改草稿", 1, null);
                });
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), same(control))).thenReturn(toolReply(edit));

        assertThrows(StreamingCancelledException.class, () -> agent.respond(question, actions, () -> ignored -> {}, control));

        assertEquals(1, proposed.get());
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    @Test
    void reportsBusinessRejectionWithoutAnotherModelCallOrApproval() {
        var actions = new ChatAgent.Actions(() -> 42, () -> draft,
                new WritingResources(false, WritingResources.DraftState.DRAFT, true), "修改", (call, version) -> {
                    throw new IllegalArgumentException("草稿版本已变化");
                });
        when(engine.execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any())).thenReturn(
                toolReply(new AgentAssistantMessage.DraftToolCall(WritingTool.REVISE_DRAFT.id(), "修改")));
        var turn = agent.respond(question, actions, () -> ignored -> {}, StreamingControl.noop());
        assertNull(turn.proposal());
        assertFalse(turn.draftRead());
        assertEquals(TEXT, turn.reply().getData().getMessageType());
        assertEquals("草稿版本已变化", turn.reply().getData().getContent());
        verify(engine).execute(eq(discussion), any(DiscussionChatTask.Input.class), any(), any());
    }

    private AiInvocationResult<AgentAssistantMessage> toolReply(AgentAssistantMessage.DraftToolCall edit) {
        var reply = AgentAssistantMessage.builder().messageType(TOOL_CALL).toolCall(edit).build();
        return new AiInvocationResult<>(reply, 1, 1, 1, "model");
    }

    private ChatAgent.Turn chat(Supplier<DraftDetailDTO> read, StreamingControl control) {
        return chat(read, control, () -> {
            var preview = new StringBuilder();
            previews.add(preview);
            return preview::append;
        });
    }

    private ChatAgent.Turn chat(Supplier<DraftDetailDTO> read, StreamingControl control,
                                               ChatAgent.Output output) {
        var actions = new ChatAgent.Actions(() -> 42, read, null, null, null);
        return agent.respond(question, actions, output, control);
    }

    private AiInvocationResult<AgentAssistantMessage> readRequest() {
        var read = AgentAssistantMessage.builder().messageType(READ_CURRENT_DRAFT).build();
        return new AiInvocationResult<>(read, null, 4, 7, "model", new AiInvocationResult.ContextUsage("model", 18, 8192));
    }
}
