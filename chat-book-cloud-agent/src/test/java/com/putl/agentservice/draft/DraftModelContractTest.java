package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.DraftPolishTask;
import com.putl.agentservice.client.task.FirstDraftTask;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.WritingPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.*;

class DraftModelContractTest {
    private final ModelTaskExecutor engine = mock(ModelTaskExecutor.class);
    private final FirstDraftTask generate = mock(FirstDraftTask.class);
    private final ArticleSummaryTask summary = mock(ArticleSummaryTask.class);
    private final ManuscriptWriter writer = new ManuscriptWriter(engine, generate);
    private final DraftCandidates candidates = new DraftCandidates(engine, mock(DraftPolishTask.class),
            summary, mock(DraftRewriteLoop.class));

    @Test
    void streamsDraftChunksOnceAndIgnoresLateOutputWithoutChangingSynchronousCalls() {
        var plan = new WritingPlan("标题", null, List.of("正文"), null, null, null);
        var preview = new StringBuilder();
        var channel = new AtomicReference<Consumer<String>>();
        var result = new AiInvocationResult<>(new ArticleDraftResult("标题", "摘要", "全文"), 3, 4, 5, "draft");
        when(engine.execute(eq(generate), any(FirstDraftTask.Manuscript.class), any(), any())).thenAnswer(call -> {
            Consumer<String> chunks = call.getArgument(2);
            if (chunks != null) {
                channel.set(chunks);
                chunks.accept("{\"content\":\"");
                chunks.accept("全");
                assertEquals("{\"content\":\"全", preview.toString());
            }
            return result;
        });
        assertSame(result, writer.write(plan, null, preview::append, StreamingControl.noop()));
        channel.get().accept("迟到的正文");
        assertEquals("{\"content\":\"全", preview.toString());
        assertSame(result, writer.write(plan, null, null, StreamingControl.noop()));
        verify(engine).execute(eq(generate), any(FirstDraftTask.Manuscript.class), isNull(), same(StreamingControl.noop()));
    }

    @Test
    void checksCancellationBeforeAndAfterSynchronousGeneration() {
        var control = mock(StreamingControl.class);
        when(control.isCancelled()).thenReturn(true);
        assertThrows(StreamingCancelledException.class, () -> writer.write(null, null, null, control));
        verifyNoInteractions(engine);
        when(control.isCancelled()).thenReturn(false);
        when(engine.execute(eq(generate), any(FirstDraftTask.Manuscript.class), isNull(), same(control))).thenAnswer(invocation -> {
            when(control.isCancelled()).thenReturn(true);
            return new AiInvocationResult<>(new ArticleDraftResult("标题", null, "全文"), 1, 2, 3, "model");
        });
        assertThrows(StreamingCancelledException.class, () -> writer.write(null, null, null, control));
        verify(engine).execute(eq(generate), any(FirstDraftTask.Manuscript.class), isNull(), same(control));
    }

    @Test
    void optionalSummaryFallsBackOnEmptyResultsAndPreservesRoutingFailures() {
        var failure = new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_TIMEOUT);
        when(engine.execute(summary, new ArticleSummaryTask.Input("标题", "正文"))).thenReturn(null).thenThrow(failure);
        assertEquals("", candidates.summary("标题", "正文").getSummary());
        assertSame(failure, assertThrows(ModelDispatchException.class, () -> candidates.summary("标题", "正文")));
    }

    @Test
    void failedPreviewCannotBeSavedEvenIfProviderReturnsACompleteDraft() {
        when(engine.execute(eq(generate), any(), any(), any())).thenAnswer(call -> {
            Consumer<String> chunks = call.getArgument(2);
            var failure = assertThrows(IllegalStateException.class, () -> chunks.accept("预览"));
            assertFalse(failure.getMessage().contains("private"));
            return new AiInvocationResult<>(new ArticleDraftResult("标题", "摘要", "全文"), 1, 1, 1, "model");
        });

        var failure = assertThrows(IllegalStateException.class, () -> writer.write(null, null,
                chunk -> { throw new IllegalArgumentException("private"); }, StreamingControl.noop()));
        assertEquals("首稿预览发送失败", failure.getMessage());
    }
}
