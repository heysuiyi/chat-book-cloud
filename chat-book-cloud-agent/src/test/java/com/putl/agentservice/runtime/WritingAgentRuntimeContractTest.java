package com.putl.agentservice.runtime;

import com.putl.agentservice.chat.ChatSceneRouter;
import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.tool.DraftTools;
import com.putl.agentservice.tool.ToolExecutor.DraftProposal;
import com.putl.agentservice.tool.WritingResources;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.READ_CURRENT_DRAFT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TEXT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TOOL_CALL;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.*;

class WritingAgentRuntimeContractTest {
    private final ModelTaskGateway gateway = mock(ModelTaskGateway.class);
    private final WritingAgentRuntime runtime = new WritingAgentRuntime(
            mock(ChatSceneRouter.class), gateway, mock(DraftRewriteLoop.class));
    private final DraftDetailDTO draft = DraftDetailDTO.builder().draftId(42).content("原稿").build();
    private final List<StringBuilder> previews = new ArrayList<>();

    @Test
    void sharesRouteButSeparatesStreamsAndPreservesLastWindowWhenTotalsAreUnknown() {
        var route = new ModelTarget("provider", "model");
        var window = new AiInvocationResult.ContextUsage("model", 37, 8192);
        var contexts = new ArrayList<ModelTaskContext>();
        when(gateway.chat(any(), any(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            Consumer<String> preview = call.getArgument(1);
            contexts.add(context);
            if (contexts.size() == 1) {
                context.getRouteAffinity().set(route);
                preview.accept("读稿");
                return readRequest();
            }
            assertSame(contexts.get(0).getRouteAffinity(), context.getRouteAffinity());
            assertEquals(route, context.getRouteAffinity().get());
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
        var output = new WritingAgentRuntime.ChatOutput() {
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
        when(gateway.chat(any(), any(), any())).thenAnswer(call -> {
            Consumer<String> chunks = call.getArgument(1);
            ModelTaskContext context = call.getArgument(0);
            channels.add(chunks);
            if (channels.size() == 1) {
                assertTrue(context.getRuntimeInstructions().contains(READ_CURRENT_DRAFT));
                chunks.accept("读稿");
                return readRequest();
            }
            channels.get(0).accept("迟到的预览");
            assertNull(context.getRuntimeInstructions());
            assertEquals(DraftReadObservation.from(draft), context.getDraftReadObservation());
            chunks.accept("<agent_preview>已读");
            chunks.accept("完");
            assertEquals("完", order.get(order.size() - 1));
            return new AiInvocationResult<>(AgentAssistantMessage.builder().messageType(TEXT).content("最终建议").build(),
                    3, 5, 7, "model");
        });
        var turn = chat(() -> { order.add("read"); return draft; }, StreamingControl.noop(), output);
        channels.get(1).accept("迟到的正文");
        assertEquals(List.of("start", "读稿", "running/null", "read", "completed/标题", "start", "已读", "完"), order);
        assertEquals("最终建议", turn.reply().getData().getContent());
        assertEquals("tagged_preview", turn.previewMode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"model", "running", "completed"})
    void changingTheSessionTargetStopsTheOldReadOrItsDelivery(String switchAt) {
        var session = AgentSessionDO.builder().targetDraftId(42).build();
        var reads = new AtomicInteger();
        when(gateway.chat(any(), any(), any())).thenAnswer(call -> {
            if ("model".equals(switchAt)) session.setTargetDraftId(43);
            return readRequest();
        });
        var output = new WritingAgentRuntime.ChatOutput() {
            public Consumer<String> startPreview() { return ignored -> {}; }
            public void draftProgress(String status, String title) {
                if (switchAt.equals(status)) session.setTargetDraftId(43);
            }
        };
        assertThrows(IllegalStateException.class, () -> runtime.chat(session, List.of(), new NotebookSummary(),
                new WritingNotebook(NotebookMode.WRITING, 1, null), () -> { reads.incrementAndGet(); return draft; },
                null, output, null, StreamingControl.noop()));
        assertEquals("completed".equals(switchAt) ? 1 : 0, reads.get());
        verify(gateway).chat(any(), any(), any());
    }

    @Test
    void rejectsADifferentDraftBeforePublishingItsTitleOrStartingASecondPreview() {
        var progress = new ArrayList<String>();
        var other = DraftDetailDTO.builder().draftId(43).title("其他稿件").content("其他正文").build();
        when(gateway.chat(any(), any(), any())).thenReturn(readRequest());
        var output = new WritingAgentRuntime.ChatOutput() {
            public Consumer<String> startPreview() { return ignored -> {}; }
            public void draftProgress(String status, String title) { progress.add(status + "/" + title); }
        };
        assertThrows(IllegalStateException.class, () -> chat(() -> other, StreamingControl.noop(), output));
        assertEquals(List.of("running/null"), progress);
        verify(gateway).chat(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"原稿", ""})
    void rejectsAChangedDraftVersionBeforeSendingTheExcerpt(String content) {
        draft.setContent(content);
        draft.setCurrentVersionNo(4);
        when(gateway.chat(any(), any(), any())).thenReturn(readRequest());
        var output = new WritingAgentRuntime.ChatOutput() {
            public Consumer<String> startPreview() { return ignored -> {}; }

            public void draftProgress(String status, String title) {
                if ("completed".equals(status)) draft.setCurrentVersionNo(5);
            }
        };
        assertThrows(IllegalStateException.class, () -> chat(() -> draft, StreamingControl.noop(), output));
        verify(gateway).chat(any(), any(), any());
    }

    @Test
    void neverAdvertisesOrFetchesAnUnlinkedDraft() {
        when(gateway.chat(any(), any(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(0);
            assertNull(context.getRuntimeInstructions());
            if (context.getDraftReadObservation() == null) return readRequest();
            assertEquals(DraftReadObservation.Status.UNAVAILABLE, context.getDraftReadObservation().status());
            return new AiInvocationResult<>(AgentAssistantMessage.builder().messageType(TEXT).content("请提供原文").build(),
                    1, 1, 1, "model");
        });
        var turn = runtime.chat(AgentSessionDO.builder().build(), List.of(), new NotebookSummary(),
                new WritingNotebook(NotebookMode.CHAT, 0, null), () -> fail("must not read"), null,
                () -> ignored -> {}, null, StreamingControl.noop());
        assertEquals("请提供原文", turn.reply().getData().getContent());
        assertNull(turn.draft());
    }

    @Test
    void previewAloneCannotCompleteAChat() {
        when(gateway.chat(any(), any(), any())).thenAnswer(call -> {
            Consumer<String> chunks = call.getArgument(1);
            chunks.accept("未完成的预览");
            return new AiInvocationResult<AgentAssistantMessage>();
        });
        assertThrows(IllegalStateException.class, () -> chat(() -> draft, StreamingControl.noop()));
    }

    @Test
    void stopsEvenWhenTheGatewaySwallowsPreviewDeliveryFailure() {
        when(gateway.chat(any(), any(), any())).thenAnswer(call -> {
            Consumer<String> chunks = call.getArgument(1);
            var stopped = assertThrows(CancellationException.class, () -> chunks.accept("先看"));
            assertFalse(stopped.getMessage().contains("private"));
            return readRequest();
        });
        var failure = assertThrows(IllegalStateException.class, () ->
                chat(() -> fail("must not read"), StreamingControl.noop(),
                        () -> text -> { throw new IllegalStateException("private"); }));
        assertFalse(failure.getMessage().contains("private"));
        verify(gateway).chat(any(), any(), any());
    }

    @Test
    void cancellingToolProgressPreventsDispatch() {
        when(gateway.chat(any(), any(), any())).thenReturn(readRequest());
        assertThrows(StreamingCancelledException.class, () -> chat(() -> fail("must not read"),
                StreamingControl.noop(), new WritingAgentRuntime.ChatOutput() {
                    public Consumer<String> startPreview() { return ignored -> {}; }
                    public void draftProgress(String status, String title) { throw new StreamingCancelledException(); }
                }));
        verify(gateway).chat(any(), any(), any());
    }

    @Test
    void preservesReadFailureWithoutSubmittingAnotherModelRequest() {
        var failure = new IllegalStateException("读稿失败");
        when(gateway.chat(any(), any(), any())).thenReturn(readRequest());
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> chat(() -> { throw failure; }, StreamingControl.noop())));
        verify(gateway).chat(any(), any(), any());
    }

    @Test
    void preservesSecondTurnDispatchFailureAfterARead() {
        var failure = new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_TIMEOUT);
        when(gateway.chat(any(), any(), any())).thenReturn(readRequest()).thenThrow(failure);
        assertSame(failure, assertThrows(ModelDispatchException.class, () -> chat(() -> draft, StreamingControl.noop())));
        verify(gateway, times(2)).chat(any(), any(), any());
    }

    @Test
    void streamsDraftChunksOnceAndIgnoresLateOutputWithoutChangingSynchronousCalls() {
        var plan = new WritingPlan("标题", null, List.of("正文"), null, null, null);
        var preview = new StringBuilder();
        var channel = new AtomicReference<Consumer<String>>();
        var result = new AiInvocationResult<>(new ArticleDraftResult("标题", "摘要", "全文"), 3, 4, 5, "draft");
        when(gateway.generateDraft(any(), any(), any())).thenAnswer(call -> {
            Consumer<String> chunks = call.getArgument(1);
            if (chunks != null) {
                channel.set(chunks);
                chunks.accept("{\"content\":\"");
                chunks.accept("全");
                assertEquals("{\"content\":\"全", preview.toString());
            }
            return result;
        });
        assertSame(result, runtime.generateDraft(plan, preview::append, StreamingControl.noop()));
        channel.get().accept("迟到的正文");
        assertEquals("{\"content\":\"全", preview.toString());
        assertSame(result, runtime.generateDraft(plan, null, StreamingControl.noop()));
        verify(gateway).generateDraft(any(), isNull(), same(StreamingControl.noop()));
    }

    @Test
    void neverSplitsSupplementaryCharactersAtDraftPreviewLimit() {
        var longDraft = DraftDetailDTO.builder().draftId(42).content("甲".repeat(11_999) + "🧪").build();
        var observation = DraftReadObservation.from(longDraft);
        assertEquals(11_999, observation.endOffset());
        assertEquals("甲".repeat(11_999), observation.excerpt());
    }

    @Test
    void secondReadRequestFallsBackToTextEvenWhenTheDraftWasFound() {
        var reads = new AtomicInteger();
        when(gateway.chat(any(), any(), any())).thenAnswer(call -> readRequest());

        var turn = chat(() -> { reads.incrementAndGet(); return draft; }, StreamingControl.noop());

        assertEquals(1, reads.get());
        assertTrue(turn.draftRead());
        assertSame(draft, turn.draft());
        assertEquals(TEXT, turn.reply().getData().getMessageType());
        assertTrue(turn.reply().getData().getContent().contains("无法继续读取"));
        verify(gateway, times(2)).chat(any(), any(), any());
    }

    @Test
    void cancellationDuringReadPreventsStartingAnotherPreviewOrModelCall() {
        var control = mock(StreamingControl.class, CALLS_REAL_METHODS);
        when(gateway.chat(any(), any(), same(control))).thenReturn(readRequest());

        assertThrows(StreamingCancelledException.class, () -> chat(() -> {
            when(control.isCancelled()).thenReturn(true);
            return draft;
        }, control));

        assertEquals(1, previews.size());
        verify(gateway).chat(any(), any(), any());
    }

    @Test
    void grantsEditingAfterReadAndStopsAtApprovalWithoutAnotherModelRequest() {
        draft.setStatus("DRAFT");
        draft.setArticleId(23);
        draft.setCurrentVersionNo(3);
        draft.setContent("稿".repeat(12_001));
        var edit = new AgentAssistantMessage.DraftToolCall(DraftTools.REVISE_DRAFT, "调整开头");
        var approval = new DraftProposal("approval-id", edit.name(), "修改草稿", 1, null);
        var proposed = new AtomicInteger();
        var actions = new WritingAgentRuntime.ChatActions(
                new WritingResources(true, WritingResources.DraftState.UNAVAILABLE, false), edit.instruction(), call -> {
                    assertSame(edit, call);
                    proposed.incrementAndGet();
                    return approval;
                });
        when(gateway.chat(any(), any(), any())).thenAnswer(invocation -> {
            ModelTaskContext input = invocation.getArgument(0);
            boolean canEdit = input.getWorkspaceTools().stream().anyMatch(spec -> edit.name().equals(spec.name()));
            assertTrue(input.getWorkspaceFacts().stream().anyMatch(item -> item.contains("写作计划")));
            if (input.getDraftReadObservation() == null) {
                assertFalse(canEdit);
                return readRequest();
            }
            assertTrue(canEdit);
            assertEquals(12_000, input.getDraftReadObservation().endOffset());
            return toolReply(edit);
        });

        var turn = runtime.chat(AgentSessionDO.builder().targetDraftId(42).build(), List.of(), new NotebookSummary(),
                new WritingNotebook(NotebookMode.WRITING, 1, null), () -> draft, null,
                () -> ignored -> {}, actions, StreamingControl.noop());

        assertSame(approval, turn.proposal());
        assertEquals(1, proposed.get());
        assertEquals(5, turn.reply().getTokenOutput());
        verify(gateway, times(2)).chat(any(), any(), any());
    }

    @Test
    void doesNotDispatchAnApprovalIfTheBindingChangesDuringTheModelCall() {
        var session = AgentSessionDO.builder().targetDraftId(42).build();
        var actions = new WritingAgentRuntime.ChatActions(
                new WritingResources(false, WritingResources.DraftState.DRAFT, true), "修改", call -> fail("不应审批"));
        when(gateway.chat(any(), any(), any())).thenAnswer(invocation -> {
            session.setTargetDraftId(43);
            return toolReply(new AgentAssistantMessage.DraftToolCall(DraftTools.REVISE_DRAFT, "调整开头"));
        });
        assertThrows(IllegalStateException.class, () -> runtime.chat(session, List.of(), new NotebookSummary(),
                new WritingNotebook(NotebookMode.WRITING, 1, null), () -> draft, null,
                () -> ignored -> {}, actions, StreamingControl.noop()));
        verify(gateway).chat(any(), any(), any());
    }

    @Test
    void reportsBusinessRejectionWithoutAnotherModelCallOrApproval() {
        var actions = new WritingAgentRuntime.ChatActions(
                new WritingResources(false, WritingResources.DraftState.DRAFT, true), "修改", call -> {
                    throw new IllegalArgumentException("草稿版本已变化");
                });
        when(gateway.chat(any(), any(), any())).thenReturn(
                toolReply(new AgentAssistantMessage.DraftToolCall(DraftTools.REVISE_DRAFT, "修改")));
        var turn = runtime.chat(AgentSessionDO.builder().targetDraftId(42).build(), List.of(), new NotebookSummary(),
                new WritingNotebook(NotebookMode.WRITING, 1, null), () -> draft, null,
                () -> ignored -> {}, actions, StreamingControl.noop());
        assertNull(turn.proposal());
        assertFalse(turn.draftRead());
        assertEquals(TEXT, turn.reply().getData().getMessageType());
        assertEquals("草稿版本已变化", turn.reply().getData().getContent());
        verify(gateway).chat(any(), any(), any());
    }

    @Test
    void checksCancellationBeforeAndAfterSynchronousGeneration() {
        var control = mock(StreamingControl.class);
        when(control.isCancelled()).thenReturn(true);
        assertThrows(StreamingCancelledException.class, () -> runtime.generateDraft(null, null, control));
        verifyNoInteractions(gateway);
        when(control.isCancelled()).thenReturn(false);
        when(gateway.generateDraft(any(), isNull(), same(control))).thenAnswer(invocation -> {
            when(control.isCancelled()).thenReturn(true);
            return new AiInvocationResult<>(new ArticleDraftResult("标题", null, "全文"), 1, 2, 3, "model");
        });
        assertThrows(StreamingCancelledException.class, () -> runtime.generateDraft(null, null, control));
        verify(gateway).generateDraft(any(), isNull(), same(control));
    }

    @Test
    void optionalSummaryFallsBackOnEmptyResultsAndPreservesRoutingFailures() {
        var failure = new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_TIMEOUT);
        when(gateway.extractSummary("标题", "正文")).thenReturn(null).thenThrow(failure);
        assertEquals("", runtime.extractSummary("标题", "正文").getSummary());
        assertSame(failure, assertThrows(ModelDispatchException.class, () -> runtime.extractSummary("标题", "正文")));
    }

    private AiInvocationResult<AgentAssistantMessage> toolReply(AgentAssistantMessage.DraftToolCall edit) {
        var reply = AgentAssistantMessage.builder().messageType(TOOL_CALL).toolCall(edit).build();
        return new AiInvocationResult<>(reply, 1, 1, 1, "model");
    }

    private WritingAgentRuntime.ChatTurn chat(Supplier<DraftDetailDTO> read, StreamingControl control) {
        return chat(read, control, () -> {
            var preview = new StringBuilder();
            previews.add(preview);
            return preview::append;
        });
    }

    private WritingAgentRuntime.ChatTurn chat(Supplier<DraftDetailDTO> read, StreamingControl control,
                                               WritingAgentRuntime.ChatOutput output) {
        return runtime.chat(AgentSessionDO.builder().targetDraftId(42).build(), List.of(), new NotebookSummary(),
                new WritingNotebook(NotebookMode.WRITING, 1, null), read, null, output, null, control);
    }

    private AiInvocationResult<AgentAssistantMessage> readRequest() {
        var read = AgentAssistantMessage.builder().messageType(READ_CURRENT_DRAFT).build();
        return new AiInvocationResult<>(read, null, 4, 7, "model", new AiInvocationResult.ContextUsage("model", 18, 8192));
    }
}
