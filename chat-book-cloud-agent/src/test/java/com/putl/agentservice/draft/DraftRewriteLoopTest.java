package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.DraftRewriteCandidateTask;
import com.putl.agentservice.client.task.DraftRewriteReviewTask;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftRewriteTurn;
import com.putl.agentservice.model.vo.DraftRewriteTurn.Review;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DraftRewriteLoopTest {

    private final ModelTaskExecutor engine = mock(ModelTaskExecutor.class);
    private final DraftRewriteCandidateTask step = mock(DraftRewriteCandidateTask.class);
    private final DraftRewriteReviewTask check = mock(DraftRewriteReviewTask.class);
    private final DraftRewriteLoop loop = new DraftRewriteLoop(engine, step, check);
    private final ArticleDraftResult original = new ArticleDraftResult("原标题", "", "原稿内容");

    @Test
    void returnsTheFirstPassingCandidateAfterTwoModelCalls() {
        ArticleDraftResult candidate = new ArticleDraftResult("新标题", "", "新内容");
        when(engine.execute(eq(step), any(DraftRewriteTurn.class))).thenReturn(reply(candidate));
        when(engine.execute(eq(check), any(DraftRewriteTurn.class))).thenReturn(reply(new Review(true, List.of())));

        assertSame(candidate, loop.rewrite(original, 4, "改写"));

        verify(engine).execute(eq(step), any(DraftRewriteTurn.class));
        verify(engine).execute(eq(check), any(DraftRewriteTurn.class));
        verifyNoMoreInteractions(engine);
    }

    @Test
    void generatesAndReviewsThenFeedsTheRejectedCandidateBackForRepair() {
        ArticleDraftResult incomplete = new ArticleDraftResult("第一版", "", "遗漏结论");
        ArticleDraftResult revised = new ArticleDraftResult("修正版", "", "补全结论");
        Review rejected = new Review(false, List.of("保留结论"));
        when(engine.execute(eq(step), any(DraftRewriteTurn.class))).thenReturn(
                reply(incomplete), reply(revised));
        when(engine.execute(eq(check), any(DraftRewriteTurn.class))).thenReturn(
                reply(rejected), reply(new Review(true, List.of())));

        assertSame(revised, loop.rewrite(original, 4, "重排结构，保留结论"));

        ArgumentCaptor<DraftRewriteTurn> calls = ArgumentCaptor.forClass(DraftRewriteTurn.class);
        var order = inOrder(engine);
        order.verify(engine).execute(eq(step), calls.capture());
        order.verify(engine).execute(eq(check), calls.capture());
        order.verify(engine).execute(eq(step), calls.capture());
        order.verify(engine).execute(eq(check), calls.capture());
        verifyNoMoreInteractions(engine);
        List<DraftRewriteTurn> turns = calls.getAllValues();
        assertSame(original, turns.get(0).original());
        assertNull(turns.get(0).candidate());
        assertEquals(incomplete, turns.get(1).candidate());
        assertNotSame(incomplete, turns.get(1).candidate());
        assertSame(incomplete, turns.get(2).candidate());
        assertSame(rejected, turns.get(2).review());
        assertEquals(revised, turns.get(3).candidate());
        assertNotSame(revised, turns.get(3).candidate());
        assertNull(turns.get(3).review());
        assertEquals(4, turns.get(3).baseVersionNo());
    }

    @Test
    void retriesPassedReviewsWithOutstandingIssuesAndExplainsBlankRejections() {
        var contradictory = new Review(true, List.of("遗漏图注"));
        when(engine.execute(eq(step), any(DraftRewriteTurn.class))).thenReturn(reply(original));
        when(engine.execute(eq(check), any(DraftRewriteTurn.class)))
                .thenReturn(reply(contradictory), reply(new Review(true, List.of())),
                        reply(new Review(false, List.of())), reply(new Review(true, List.of())));

        assertSame(original, loop.rewrite(original, 4, "调整结构"));
        assertSame(original, loop.rewrite(original, 5, "调整措辞"));

        var turns = ArgumentCaptor.forClass(DraftRewriteTurn.class);
        verify(engine, times(4)).execute(eq(step), turns.capture());
        assertSame(contradictory, turns.getAllValues().get(1).review());
        assertNull(turns.getAllValues().get(2).review());
        assertEquals(List.of("重新对照原稿和用户要求，补齐尚未完成的修改"),
                turns.getAllValues().get(3).review().issues());
    }

    @Test
    void rejectsCandidateWhenReviewerReturnsNoResult() {
        when(engine.execute(eq(step), any(DraftRewriteTurn.class))).thenReturn(reply(original));
        when(engine.execute(eq(check), any(DraftRewriteTurn.class))).thenReturn(reply(null));

        assertThrows(IllegalStateException.class, () -> loop.rewrite(original, 4, "改写"));

        verify(engine).execute(eq(step), any(DraftRewriteTurn.class));
        verify(engine).execute(eq(check), any(DraftRewriteTurn.class));
        verifyNoMoreInteractions(engine);
    }

    @Test
    void rejectsInvalidCandidatesBeforeCallingTheReviewerAndStopsAfterTwoAttempts() {
        when(engine.execute(eq(step), any(DraftRewriteTurn.class))).thenReturn(reply(null));

        assertThrows(IllegalStateException.class, () -> loop.rewrite(original, 4, "改写"));

        ArgumentCaptor<DraftRewriteTurn> calls = ArgumentCaptor.forClass(DraftRewriteTurn.class);
        verify(engine, times(2)).execute(eq(step), calls.capture());
        assertEquals(List.of("请返回含有标题和完整正文的候选"),
                calls.getAllValues().get(1).review().issues());
        verifyNoMoreInteractions(engine);
    }

    @Test
    void invalidCandidateOnlySuppliesFeedbackAndDoesNotReachTheReviewer() {
        var invalid = new ArticleDraftResult("长".repeat(256), "", "不应交给评审");
        when(engine.execute(eq(step), any(DraftRewriteTurn.class))).thenReturn(reply(invalid)).thenReturn(reply(original));
        when(engine.execute(eq(check), any(DraftRewriteTurn.class))).thenReturn(reply(new Review(true, List.of())));

        assertSame(original, loop.rewrite(original, 4, "改写"));

        var calls = ArgumentCaptor.forClass(DraftRewriteTurn.class);
        verify(engine, times(2)).execute(eq(step), calls.capture());
        var retry = calls.getAllValues().get(1);
        assertNull(retry.candidate());
        assertEquals(List.of("候选标题不能超过 255 个字符"), retry.review().issues());
        verify(engine).execute(eq(check), calls.capture());
        var reviewed = calls.getValue();
        assertEquals(original, reviewed.candidate());
        assertNotSame(original, reviewed.candidate());
        assertNull(reviewed.review());
    }

    @Test
    void stopsWhenBothCandidatesAreRejected() {
        when(engine.execute(eq(step), any(DraftRewriteTurn.class))).thenReturn(reply(original));
        when(engine.execute(eq(check), any(DraftRewriteTurn.class)))
                .thenReturn(reply(new Review(false, List.of("遗漏要求"))));

        assertThrows(IllegalStateException.class, () -> loop.rewrite(original, 4, "改写"));

        verify(engine, times(2)).execute(eq(step), any(DraftRewriteTurn.class));
        verify(engine, times(2)).execute(eq(check), any(DraftRewriteTurn.class));
        verifyNoMoreInteractions(engine);
    }

    private <T> AiInvocationResult<T> reply(T data) {
        return new AiInvocationResult<>(data, 0, 0, 0, "test");
    }
}
