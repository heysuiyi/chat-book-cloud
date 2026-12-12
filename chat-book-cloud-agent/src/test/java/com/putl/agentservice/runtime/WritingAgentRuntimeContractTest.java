package com.putl.agentservice.runtime;

import com.putl.agentservice.chat.ChatSceneRouter;
import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.READ_CURRENT_DRAFT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TEXT;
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

    private WritingAgentRuntime.ChatTurn chat(Supplier<DraftDetailDTO> read, StreamingControl control) {
        return runtime.chat(AgentSessionDO.builder().targetDraftId(42).build(), List.of(), new NotebookSummary(),
                new WritingNotebook(NotebookMode.WRITING, 1, null), read, null, () -> {
                    var preview = new StringBuilder();
                    previews.add(preview);
                    return preview::append;
                }, null, control);
    }

    private AiInvocationResult<AgentAssistantMessage> readRequest() {
        var read = AgentAssistantMessage.builder().messageType(READ_CURRENT_DRAFT).build();
        return new AiInvocationResult<>(read, null, 4, 7, "model", new AiInvocationResult.ContextUsage("model", 18, 8192));
    }
}
