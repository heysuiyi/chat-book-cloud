package com.putl.agentservice.notebook;

import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WritingPlanServiceTest {
    @Test
    void refusesToPersistAnOrphanDraftWhenTheArticleServiceOmitsTheWorkspace() {
        var sessions = mock(AgentSessionMapper.class);
        var plans = new WritingPlanService(sessions);
        when(sessions.selectOne(any())).thenReturn(AgentSessionDO.builder().id(11).userId(7).build());
        assertThrows(IllegalStateException.class, () -> plans.commitToolFirstDraft(11, "7",
                () -> CreateDraftResponse.builder().draftId(42).versionNo(1).build()));
        verify(sessions, never()).updateById(any(AgentSessionDO.class));
    }

    @Test
    void neverRebindsAnArticleFoundWhenLockingTheSession() {
        var sessions = mock(AgentSessionMapper.class);
        var plans = new WritingPlanService(sessions);
        when(sessions.selectOne(any())).thenReturn(
                AgentSessionDO.builder().id(11).userId(7).targetArticleId(42).build());

        assertThrows(IllegalArgumentException.class,
                () -> plans.commitToolFirstDraft(11, "7", () -> fail("不应创建新稿")));
        verify(sessions, never()).updateById(any(AgentSessionDO.class));
    }
}
