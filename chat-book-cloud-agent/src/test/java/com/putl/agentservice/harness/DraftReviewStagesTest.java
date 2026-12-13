package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DraftReviewStagesTest {
    @Test
    void passesTheCompletePublishedArticleToReviewEvenBeyondTheDefaultContextBudget() {
        String content = "正文".repeat(33_000) + "🧪";
        var candidate = new ArticleDraftResult("标题", null, content);
        var result = DraftReviewStages.attempt(StreamingControl.noop(), () -> candidate,
                draft -> true, draft -> content.equals(draft.getContent()) && draft.getSummary() == null, Boolean::booleanValue);
        assertTrue(result.reviewed());
        assertTrue(result.accepted());
        assertSame(candidate, result.candidate());
    }

    @Test
    void cancellationBetweenStagesNeverStartsReview() {
        var control = mock(StreamingControl.class);
        assertThrows(StreamingCancelledException.class, () -> DraftReviewStages.attempt(control, () -> {
            when(control.isCancelled()).thenReturn(true);
            return new ArticleDraftResult("标题", "", "正文");
        }, draft -> true, draft -> fail("不应评审"), Boolean::booleanValue));
    }

    @Test
    void onlyThePublishedVersionCanBeAccepted() {
        var candidate = new ArticleDraftResult("标题", "摘要", "原文");
        assertThrows(IllegalStateException.class, () -> DraftReviewStages.attempt(StreamingControl.noop(),
                () -> candidate, draft -> true, draft -> {
                    draft.setContent("评审改写");
                    return true;
                }, Boolean::booleanValue));
        assertEquals("原文", candidate.getContent());
    }
}
