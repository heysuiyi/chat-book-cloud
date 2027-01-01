package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.draft.FirstDraftAuthorization;
import com.putl.agentservice.harness.ChatAgent;
import online.putl.harness.ConversationStore;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingResources.DraftVersion;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.READ_CURRENT_DRAFT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TEXT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TOOL_CALL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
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
        assertThrows(IllegalArgumentException.class, () -> tools.propose(new DraftToolCall("publish_article", null), "8", 12, null, ignored -> {}));
        var document = new PlanDocumentService.Document(3, "# 文章主题\n\n## 从案例展开");
        var plan = PlanDocumentService.forWriting(document.markdown());
        when(approvals.request("8", DRAFT, 12, 3, JsonUtil.getObjectMapper().valueToTree(plan))).thenReturn("approval");
        when(workspace.currentPlan(12, "8")).thenReturn(document);

        when(plans.requireOwnedSession(12, "8")).thenReturn(
                AgentSessionDO.builder().id(12).userId(8).build());
        var proposal = tools.propose(new DraftToolCall(DRAFT, null), "8", 12, null, ignored -> {});

        verify(plans).requireOwnedSession(12, "8");
        org.mockito.Mockito.verifyNoMoreInteractions(plans);
        assertEquals("approval", proposal.approvalId());
        assertEquals(plan, proposal.plan());
        assertEquals(3, proposal.planVersion());
    }

    @Test
    void neverRequestsApprovalForANewDraftWhenTheSessionAlreadyHasAnArticle() {
        when(workspace.currentPlan(12, "8")).thenReturn(new PlanDocumentService.Document(3, "# 文章主题"));
        when(plans.requireOwnedSession(12, "8")).thenReturn(
                AgentSessionDO.builder().id(12).userId(8).targetArticleId(42).build());

        assertThrows(IllegalArgumentException.class,
                () -> tools.propose(new DraftToolCall(DRAFT, null), "8", 12, null, ignored -> {}));
        assertThrows(IllegalArgumentException.class, () -> tools.decideDraft("8", 12, "old", true));
        verifyNoInteractions(approvals);
    }

    @Test
    void requiresTheSameDraftAndVersionBeforeFreezingAnApproval() {
        var call = new DraftToolCall(WritingTool.PROJECT_REVISION.id(), "补充出处");
        var args = ApprovalArguments.builder().draftId(24).draftVersion(5).planVersion(2).build();
        when(workspace.bind(eq("8"), eq(12), eq(call), any())).thenReturn(args);

        assertThrows(ApprovalConflict.class, () -> tools.propose(call, "8", 12, new DraftVersion(24, 4), ignored -> {}));
        assertThrows(ApprovalConflict.class, () -> tools.propose(call, "8", 12, new DraftVersion(25, 5), ignored -> {}));
        assertThrows(ApprovalConflict.class, () -> tools.propose(call, "8", 12, null, ignored -> {}));
        verifyNoInteractions(approvals);

        when(approvals.request("8", call.name(), 12, 2, JsonUtil.getObjectMapper().valueToTree(args))).thenReturn("ok");
        var proposal = tools.propose(call, "8", 12, new DraftVersion(24, 5), ignored -> {});
        assertEquals("ok", proposal.approvalId());
        assertEquals(5, proposal.draftVersion());
    }

    @Test
    void aNewVersionDuringChatStopsBeforeApprovalWithoutReplayingTheModel() {
        var engine = mock(ModelTaskExecutor.class);
        var discussion = mock(DiscussionChatTask.class);
        var chat = new ChatAgent(engine, discussion, mock(WebSearch.class));
        var snapshot = DraftDetailDTO.builder().draftId(24).currentVersionNo(4).status("DRAFT").content("原稿").build();
        var call = new DraftToolCall(WritingTool.REVISE_DRAFT.id(), "修改开头");
        var read = AgentAssistantMessage.builder().messageType(READ_CURRENT_DRAFT).build();
        var edit = AgentAssistantMessage.builder().messageType(TOOL_CALL).toolCall(call).build();
        when(engine.execute(eq(discussion), any(), any(), any()))
                .thenReturn(new AiInvocationResult<>(read, 2, 3, 1, "test"), new AiInvocationResult<>(edit, 5, 7, 1, "test"));
        when(workspace.bind(eq("8"), eq(12), eq(call), any()))
                .thenReturn(ApprovalArguments.builder().draftId(24).draftVersion(5).build());
        var actions = new ChatAgent.Actions(() -> 24, () -> snapshot, WritingResources.forDraft(snapshot, false),
                call.instruction(), (operation, version) -> tools.propose(operation, "8", 12, version, ignored -> {}));

        var turn = chat.respond(new ChatAgent.Request(ConversationStore.memory(), "写作对话", null, null, null, "manual", null), actions,
                () -> ignored -> {}, StreamingControl.noop());

        assertNull(turn.proposal());
        assertEquals(TEXT, turn.reply().getData().getMessageType());
        assertEquals("稿件或版本已变化，请重新读取后再发起操作。", turn.reply().getData().getContent());
        assertEquals(10, turn.reply().getTokenOutput());
        verify(engine, times(2)).execute(eq(discussion), any(), any(), any());
        verifyNoInteractions(approvals);
    }

    @Test
    void aDeclineCannotFreezeOrStartWriting() {
        assertNull(tools.decideDraft("8", 12, "approval", false));

        verify(plans).requireOwnedSession(12, "8");
        verify(approvals).decide("8", 12, "approval", false);
        verifyNoInteractions(workspace);
    }

    @Test
    void rendersOnlyRecordedReviewFindingsAndNeverTreatsAnEmptyListAsVerification() {
        var mapper = JsonUtil.getObjectMapper();
        var empty = mapper.valueToTree(Map.of("baseVersionNo", 3, "findings", List.of()));
        String summary = ToolConfirmation.describe("review_draft", empty);
        assertTrue(summary.contains("稿件 v3"));
        assertTrue(summary.contains("仍需自行核实"));
        var report = mapper.valueToTree(Map.of("baseVersionNo", 4, "findings", List.of(
                Map.of("status", "MISSING", "claim", "[示例](地址)", "explanation", "请补充资料"),
                Map.of("status", "SUPPORTED", "claim", "有来源", "explanation", "见原文",
                        "evidence", List.of(Map.of("sourceId", "原稿", "locator", "段落二", "quote", "已核对"))))));
        String detailed = ToolConfirmation.describe("review_draft", report);
        assertTrue(detailed.contains("缺少依据"));
        assertTrue(detailed.contains("请补充资料"));
        assertTrue(detailed.contains("原稿 段落二「已核对」"));
        assertTrue(detailed.contains("\\[示例\\]"));
    }

    @Test
    void confirmsOnlyTheOperationAndVersionInTheCompletedReceipt() {
        var mapper = JsonUtil.getObjectMapper();
        var plan = mapper.valueToTree(Map.of("version", 4, "markdown", "计划正文"));
        assertTrue(ToolConfirmation.describe("save_writing_plan", plan).contains("v4"));
        assertNull(ToolConfirmation.describe("read_writing_plan", plan));
        assertNull(ToolConfirmation.describe("publish_article_draft", plan));
        assertTrue(ToolConfirmation.describe("publish_article_draft",
                mapper.valueToTree(Map.of("status", "PENDING_REVIEW"))).contains("待审核"));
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
    void aMatchingFirstDraftReceiptCanBeReplayedAfterTheDraftVersionChanges() {
        var draft = approvedDraft(12, 3, 3);
        var result = tools.resultForModel("8", 12, "approval", ignored -> {});
        assertEquals(draft, result.draft());
        assertTrue(result.content().contains("\"saved\":true"));
    }

    @ParameterizedTest
    @CsvSource({"0,,", "0,12,", "3,13,3", "3,12,4"})
    void cannotReportAnUnrelatedArticleAsAnApprovedDraft(int approvedVersion, Integer sourceId, Integer sourceVersion) {
        approvedDraft(sourceId, sourceVersion, approvedVersion);
        assertThrows(IllegalArgumentException.class, () -> tools.resultForModel("8", 12, "approval", ignored -> {}));
    }

    private DraftDetailDTO approvedDraft(Integer sourceId, Integer sourceVersion, int approvedVersion) {
        when(approvals.read("8", 12, "approval")).thenReturn(new ToolApprovalService.Approval(
                DRAFT, 12, approvedVersion, ARGUMENTS, ToolApprovalService.Status.APPROVED));
        var draft = DraftDetailDTO.builder().draftId(24).articleId(42).userId(8).status("DRAFT")
                .sourceSessionId(sourceId).sourcePlanVersion(sourceVersion).currentVersionNo(5).build();
        when(workspace.requireDraft(eq(12), eq("8"), any())).thenReturn(draft);
        return draft;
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
        when(plans.requireOwnedSession(12, "8")).thenReturn(AgentSessionDO.builder().id(12).userId(8).build());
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
