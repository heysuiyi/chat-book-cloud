package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.draft.FirstDraftAuthorization;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.workspace.WritingTool;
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

    private static final String DRAFT = WritingTool.START_ARTICLE_DRAFT.id();
    private static final WritingPlan PLAN = new WritingPlan("文章主题", "", List.of("从案例展开"), null, null, null);
    private static final JsonNode ARGUMENTS = JsonUtil.getObjectMapper().valueToTree(PLAN);

    private final ToolApprovalService approvals = mock(ToolApprovalService.class);
    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final WorkspaceToolActions workspace = mock(WorkspaceToolActions.class);
    private final ToolExecutor tools = new ToolExecutor(approvals, plans, workspace,
            mock(ToolActivityUpdates.class));

    @Test
    void registersOnlyKnownActionsAndDoesNotWriteAPlanWhenProposed() {
        assertThrows(IllegalArgumentException.class, () -> tools.propose(new DraftToolCall("publish_article", null), "8", 12, ignored -> {}));
        var document = new PlanDocumentService.Document(3, "# 文章主题\n\n## 从案例展开");
        var plan = PlanDocumentService.forWriting(document.markdown());
        when(approvals.request("8", DRAFT, 12, 3, JsonUtil.getObjectMapper().valueToTree(plan))).thenReturn("approval");
        when(workspace.currentPlan(12, "8")).thenReturn(document);

        when(plans.requireOwnedSession(12, "8")).thenReturn(
                com.putl.agentservice.mapper.entity.AgentSessionDO.builder().id(12).userId(8).build());
        var proposal = tools.propose(new DraftToolCall(DRAFT, null), "8", 12, ignored -> {});

        verify(plans).requireOwnedSession(12, "8");
        org.mockito.Mockito.verifyNoMoreInteractions(plans);
        assertEquals("approval", proposal.approvalId());
        assertEquals(plan, proposal.plan());
        assertEquals(3, proposal.planVersion());
    }

    @Test
    void aDeclineCannotFreezeOrStartWriting() {
        assertNull(tools.decideDraft("8", 12, "approval", false));

        verify(plans).requireOwnedSession(12, "8");
        verify(approvals).decide("8", 12, "approval", false);
        verifyNoInteractions(workspace);
    }

    @Test
    void returnsTheCompletePlanSoAnUpdateCanPreserveAllSections() {
        String markdown = "完整计划正文".repeat(3000) + "\n## 最后一节";
        JsonNode result = JsonUtil.getObjectMapper().valueToTree(
                Map.of("modelResult", Map.of("version", 4, "markdown", markdown)));
        when(approvals.read("8", 12, "approval")).thenReturn(new ToolApprovalService.Approval(
                WritingTool.READ_WRITING_PLAN.id(), 12, 4, null, ToolApprovalService.Status.COMPLETED, result));

        var replayed = tools.resultForModel("8", 12, "approval", ignored -> {});
        assertTrue(replayed.content().contains("## 最后一节"));
        assertNull(replayed.draft());
        verifyNoInteractions(workspace);
    }

    @Test
    void doesNotReadADraftWhenAResultHasNotBeenApproved() {
        when(approvals.read("8", 12, "approval")).thenReturn(new ToolApprovalService.Approval(
                DRAFT, 12, 0, ARGUMENTS, ToolApprovalService.Status.PENDING));

        assertThrows(IllegalArgumentException.class, () -> tools.resultForModel("8", 12, "approval", ignored -> {}));

        verifyNoInteractions(workspace);
    }

    @Test
    void rejectsADraftPreparedFromAnEarlierPlanVersion() {
        when(workspace.currentPlan(12, "8")).thenReturn(new PlanDocumentService.Document(4, "# 新计划"));

        assertThrows(IllegalArgumentException.class, () -> tools.requireCurrentDraftPlan("8", 12, 3));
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

        assertEquals(new FirstDraftAuthorization.ApprovedDraftMaterial(PLAN, 0), tools.approvedDraftMaterial("8", request));
        verify(plans).requireOwnedSession(12, "8");
        org.mockito.Mockito.verifyNoMoreInteractions(plans);
    }
}
