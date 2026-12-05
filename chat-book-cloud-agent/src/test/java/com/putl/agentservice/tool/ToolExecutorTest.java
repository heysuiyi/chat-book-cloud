package com.putl.agentservice.tool;

import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import com.fasterxml.jackson.databind.JsonNode;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ToolExecutorTest {

    private static final String DRAFT = ToolRegistry.START_ARTICLE_DRAFT;
    private static final WritingPlan PLAN = new WritingPlan("文章主题", "", List.of("从案例展开"), null, null, null);
    private static final JsonNode ARGUMENTS = JsonUtil.getObjectMapper().valueToTree(PLAN);

    private final ToolAuthorizationService authorization = mock(ToolAuthorizationService.class);
    private final ToolApprovalService approvals = mock(ToolApprovalService.class);
    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final ToolExecutor tools = new ToolExecutor(new ToolRegistry(), authorization, approvals, plans,
            mock(WorkspaceToolActions.class));

    @Test
    void registersOnlyKnownActionsAndDoesNotWriteAPlanWhenProposed() {
        assertThrows(IllegalArgumentException.class, () -> tools.proposeDraft("publish_article", "8", 12, 4, PLAN));
        when(approvals.request("8", DRAFT, 12, 4, ARGUMENTS)).thenReturn("approval");

        var proposal = tools.proposeDraft(DRAFT, "8", 12, 4, PLAN);

        verify(authorization).requireDraftProposal("8", 12, 4, PLAN);
        verifyNoInteractions(plans);
        assertEquals("approval", proposal.approvalId());
        assertEquals(PLAN, proposal.plan());
    }

    @Test
    void aDeclineCannotFreezeOrStartWriting() {
        assertNull(tools.decideDraft("8", 12, "approval", false));

        verify(plans).requireOwnedSession(12, "8");
        verify(approvals).decide("8", 12, "approval", false);
        verifyNoInteractions(authorization);
    }

    @Test
    void authorizesOnlyTheConfirmedPlanVersionAndGenerationMode() {
        var approved = new ToolApprovalService.Approval(DRAFT, 12, 4, ARGUMENTS, ToolApprovalService.Status.APPROVED);
        when(approvals.decide("8", 12, "approval", true)).thenReturn(approved);
        when(plans.freezeApprovedDraftPlan("8", 12, 4, PLAN)).thenReturn(5);
        when(approvals.requireApproved("8", 12, "approval")).thenReturn(approved);
        var handoff = tools.decideDraft("8", 12, "approval", true);
        GenerateDraftRequest request = new GenerateDraftRequest();
        request.setSessionId(handoff.sessionId());
        request.setApprovalId(handoff.approvalId());
        request.setPlanVersion(4);
        assertThrows(IllegalArgumentException.class, () -> tools.requireDraftAuthorization("8", request));
        request.setPlanVersion(handoff.planVersion());
        request.setGenerationMode(GenerateDraftRequest.GenerationMode.SECTIONAL);
        assertThrows(IllegalArgumentException.class, () -> tools.requireDraftAuthorization("8", request));
        request.setGenerationMode(null);

        tools.requireDraftAuthorization("8", request);

        verify(authorization).requireApprovedDraft("8", 12, 5, PLAN);
    }
}
