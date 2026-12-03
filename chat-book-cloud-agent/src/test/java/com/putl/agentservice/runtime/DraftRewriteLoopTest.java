package com.putl.agentservice.runtime;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.DraftRewriteReviewTask;
import com.putl.agentservice.client.task.DraftRewriteDecisionTask;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftRewriteTurn;
import com.putl.agentservice.model.vo.DraftRewriteTurn.Action;
import com.putl.agentservice.model.vo.DraftRewriteTurn.Decision;
import com.putl.agentservice.model.vo.DraftRewriteTurn.Review;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DraftRewriteLoopTest {

    private final ModelTaskExecutor engine = mock(ModelTaskExecutor.class);
    private final DraftRewriteDecisionTask step = mock(DraftRewriteDecisionTask.class);
    private final DraftRewriteReviewTask check = mock(DraftRewriteReviewTask.class);
    private final DraftRewriteLoop loop = new DraftRewriteLoop(engine, step, check);
    private final ArticleDraftResult original = new ArticleDraftResult("原标题", "", "原稿内容");

    @Test
    void feedsReadAndValidationObservationsBackAndReturnsOnlyPassingRevision() {
        ArticleDraftResult incomplete = new ArticleDraftResult("第一版", "", "遗漏结论");
        ArticleDraftResult revised = new ArticleDraftResult("修正版", "", "补全结论");
        Review rejected = new Review(false, List.of("保留结论"));
        when(engine.execute(eq(step), any(ModelTaskContext.class))).thenReturn(
                reply(new Decision(Action.READ_DRAFT, null)),
                reply(new Decision(Action.REWRITE, incomplete)),
                reply(new Decision(Action.VALIDATE, null)),
                reply(new Decision(Action.REWRITE, revised)),
                reply(new Decision(Action.VALIDATE, null)),
                reply(new Decision(Action.FINISH, null)));
        when(engine.execute(eq(check), any(ModelTaskContext.class))).thenReturn(
                reply(rejected), reply(new Review(true, List.of())));

        assertSame(revised, loop.rewrite(original, 4, "重排结构，保留结论"));

        ArgumentCaptor<ModelTaskContext> calls = ArgumentCaptor.forClass(ModelTaskContext.class);
        verify(engine, times(6)).execute(eq(step), calls.capture());
        List<DraftRewriteTurn> turns = calls.getAllValues().stream().map(ModelTaskContext::getDraftEditTurn).toList();
        assertNull(turns.get(0).original());
        assertSame(original, turns.get(1).original());
        assertSame(incomplete, turns.get(2).candidate());
        assertSame(rejected, turns.get(3).review());
        assertNull(turns.get(4).review());
        assertEquals(List.of(Action.FINISH), turns.get(5).allowedActions());
        assertEquals(4, turns.get(5).baseVersionNo());
    }

    @Test
    void rejectsPrematureFinish() {
        when(engine.execute(eq(step), any(ModelTaskContext.class))).thenReturn(reply(new Decision(Action.FINISH, null)));

        assertThrows(IllegalStateException.class, () -> loop.rewrite(original, 4, "改写"));

        verify(engine).execute(eq(step), any(ModelTaskContext.class));
        verifyNoMoreInteractions(engine);
    }

    @Test
    void stopsAfterSixActionsWithoutReturningAnUnvalidatedDraft() {
        when(engine.execute(eq(step), any(ModelTaskContext.class))).thenReturn(
                reply(new Decision(Action.READ_DRAFT, null)), reply(new Decision(Action.REWRITE, null)));

        assertThrows(IllegalStateException.class, () -> loop.rewrite(original, 4, "改写"));

        verify(engine, times(6)).execute(eq(step), any(ModelTaskContext.class));
        verifyNoMoreInteractions(engine);
    }

    private <T> AiInvocationResult<T> reply(T data) {
        return new AiInvocationResult<>(data, 0, 0, 0, "test");
    }
}
