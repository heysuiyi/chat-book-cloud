package com.putl.agentservice.tool;

import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import com.fasterxml.jackson.databind.JsonNode;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ToolExecutorTest {

    private static final String DRAFT = DraftTools.START_ARTICLE_DRAFT;
    private static final WritingPlan PLAN = new WritingPlan("文章主题", "", List.of("从案例展开"), null, null, null);
    private static final JsonNode ARGUMENTS = JsonUtil.getObjectMapper().valueToTree(PLAN);

    private final ToolAuthorizationService authorization = mock(ToolAuthorizationService.class);
    private final ToolApprovalService approvals = mock(ToolApprovalService.class);
    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final WorkspaceToolActions workspace = mock(WorkspaceToolActions.class);
    private final ToolExecutor tools = new ToolExecutor(new ToolRegistry(), authorization, approvals, plans, workspace);

    @Test
    void registersOnlyKnownActionsAndDoesNotWriteAPlanWhenProposed() {
        assertThrows(IllegalArgumentException.class, () -> tools.proposeDraft("publish_article", "8", 12, PLAN));
        when(approvals.request("8", DRAFT, 12, 0, ARGUMENTS)).thenReturn("approval");
        when(workspace.planForWriting(12, "8")).thenReturn(PLAN);

        var proposal = tools.propose(new DraftToolCall(DRAFT, null), "8", 12);

        verify(authorization).requireDraftProposal("8", 12, PLAN);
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
    void returnsTheCompletePlanSoAnUpdateCanPreserveAllSections() {
        String markdown = "完整计划正文".repeat(3000) + "\n## 最后一节";
        JsonNode result = JsonUtil.getObjectMapper().valueToTree(
                Map.of("modelResult", Map.of("version", 4, "markdown", markdown)));
        when(approvals.read("8", 12, "approval")).thenReturn(new ToolApprovalService.Approval(
                PlanTools.READ_WRITING_PLAN, 12, 4, null, ToolApprovalService.Status.COMPLETED, result));

        assertTrue(tools.resultForModel("8", 12, "approval").contains("## 最后一节"));
    }

    @Test
    void usesTheApprovedMaterialWithoutConfirmingALegacyPlan() {
        var approved = new ToolApprovalService.Approval(DRAFT, 12, 0, ARGUMENTS, ToolApprovalService.Status.APPROVED);
        when(approvals.decide("8", 12, "approval", true)).thenReturn(approved);
        when(approvals.requireApproved("8", 12, "approval")).thenReturn(approved);
        var handoff = tools.decideDraft("8", 12, "approval", true);
        GenerateDraftRequest request = new GenerateDraftRequest();
        request.setSessionId(handoff.sessionId());
        request.setApprovalId(handoff.approvalId());
        request.setGenerationMode(GenerateDraftRequest.GenerationMode.SECTIONAL);
        assertThrows(IllegalArgumentException.class, () -> tools.approvedDraftMaterial("8", request));
        request.setGenerationMode(null);

        assertEquals(PLAN, tools.approvedDraftMaterial("8", request));
        verify(plans).requireOwnedSession(12, "8");
        org.mockito.Mockito.verifyNoMoreInteractions(plans);
    }
}
