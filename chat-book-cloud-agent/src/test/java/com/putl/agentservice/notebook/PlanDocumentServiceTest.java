package com.putl.agentservice.notebook;

import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.PlanDocuments;
import com.putl.agentservice.mapper.PlanDocuments.LockedSession;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlanDocumentServiceTest {
    private static final String APPROVAL_ID = "8970b8ab-95b8-47a1-88d8-f18fb2314ccd";
    private final PlanDocuments documents = mock(PlanDocuments.class);
    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final PlanDocumentService service = new PlanDocumentService(plans, documents);

    @Test
    void savesTheApprovedMarkdownAndRejectsAStaleEdit() {
        var session = AgentSessionDO.builder().id(12).userId(8).build();
        when(plans.requireOwnedSession(12, "8")).thenReturn(session);
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 4,
                new WritingPlan("旧计划", "", List.of("旧大纲"), null, null, null)));
        assertEquals(new PlanDocumentService.Document(0, ""), service.current(12, "8"));
        when(documents.lockSession(12, "8")).thenReturn(new LockedSession(12, null, null));
        String markdown = "# 新计划\n\n- 先整理证据\n- 再写正文";
        var saved = service.save(12, "8", 0, markdown, APPROVAL_ID);
        when(documents.current(12)).thenReturn(saved);

        assertEquals(1, saved.version());
        assertEquals(markdown, service.current(12, "8").markdown());
        verify(documents).insert(12, 1, markdown);
        verify(documents).insertApproval(12, APPROVAL_ID, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> service.save(12, "8", 0, "# 过期修改", APPROVAL_ID));
    }

    @Test
    void refusesToWriteWhenTheLockedSessionAlreadyHasADraft() {
        when(documents.lockSession(12, "8")).thenReturn(new LockedSession(12, 24, null));

        assertThrows(IllegalArgumentException.class, () -> service.save(12, "8", 2, "# 拟修改", APPROVAL_ID));

        verify(documents, never()).insert(12, 3, "# 拟修改");
    }

    @Test
    void anArticleOnlySessionKeepsItsPlanReadableButLocked() {
        var session = AgentSessionDO.builder().id(12).userId(8).targetArticleId(42).build();
        when(plans.requireOwnedSession(12, "8")).thenReturn(session);
        when(documents.lockSession(12, "8")).thenReturn(new LockedSession(12, null, 42));
        when(documents.current(12)).thenReturn(new PlanDocumentService.Document(2, "# 原计划"));

        var plan = service.currentInSession(12, "8");
        assertTrue(plan.draftBound());
        assertEquals("# 原计划", plan.document().markdown());
        assertThrows(IllegalArgumentException.class, () -> service.save(12, "8", 2, "# 替换", APPROVAL_ID));
        verify(documents, never()).insert(12, 3, "# 替换");
    }
}
