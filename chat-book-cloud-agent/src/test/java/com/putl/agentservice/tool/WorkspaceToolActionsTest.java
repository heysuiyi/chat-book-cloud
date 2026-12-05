package com.putl.agentservice.tool;

import com.putl.agentservice.draft.DraftRevisionService;
import com.putl.agentservice.draft.ProjectCandidateConfirmation;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorkspaceToolActionsTest {

    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final DraftRevisionService drafts = mock(DraftRevisionService.class);
    private final WorkspaceToolActions actions = new WorkspaceToolActions(plans, articles, drafts,
            mock(ProjectCandidateConfirmation.class), mock(ToolApprovalService.class),
            mock(com.putl.agentservice.notebook.PlanDocumentService.class));

    @Test
    void approvalBindsTheCurrentDraftAndRejectsAVersionChangeBeforeExecution() {
        var session = ownedSession();
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)), CommonResult.success(draft(5)));

        var args = actions.bind("8", 12, new DraftToolCall(ToolRegistry.REVIEW_DRAFT, null));

        assertEquals(4, args.draftVersion());
        assertThrows(IllegalArgumentException.class, () -> actions.execute(ToolRegistry.REVIEW_DRAFT, "8", 12, args, null));
        verifyNoInteractions(drafts);
    }

    @Test
    void openingAnEditorReturnsTheCurrentDraftWithoutInvokingWritingServices() {
        var session = ownedSession();
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        var draft = draft(4);
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft));

        var args = actions.bind("8", 12, new DraftToolCall(ToolRegistry.OPEN_DRAFT_EDITOR, null));
        var result = actions.execute(ToolRegistry.OPEN_DRAFT_EDITOR, "8", 12, args, null);

        assertEquals(draft, result.editorDraft());
        verifyNoInteractions(drafts);
    }

    private AgentSessionDO ownedSession() {
        var session = AgentSessionDO.builder().id(12).userId(8).targetDraftId(24).build();
        when(plans.requireOwnedSession(12, "8")).thenReturn(session);
        return session;
    }

    private DraftDetailDTO draft(int version) {
        return DraftDetailDTO.builder().draftId(24).articleId(42).userId(8).currentVersionNo(version)
                .status("DRAFT").content("稿件正文").build();
    }
}
