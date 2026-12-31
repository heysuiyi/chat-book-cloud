package com.putl.agentservice.tool;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.draft.ProjectCandidateConfirmation;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.workspace.WritingPermissions;
import com.putl.agentservice.workspace.WritingResources.DraftVersion;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongConsumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DirectToolsTest {
    private final ToolApprovalService approvals = mock(ToolApprovalService.class);
    private final WorkspaceToolActions workspace = mock(WorkspaceToolActions.class);
    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final FirstDraftService drafts = mock(FirstDraftService.class);
    private final ToolReceipts receipts = mock(ToolReceipts.class);
    private final WritingPermissions permissions = mock(WritingPermissions.class);
    private final ToolExecutor tools = new ToolExecutor(approvals, plans, workspace, mock(ToolActivityUpdates.class));
    private final DirectTools direct = new DirectTools(tools, workspace, drafts, receipts, permissions);
    private final DirectTools.Input input = new DirectTools.Input("8", 12, "message", null, List.of(),
            StreamingControl.noop(), ignored -> {});
    private final DraftToolCall delete = new DraftToolCall(WritingTool.DELETE_DRAFT.id(), null);
    private final DraftVersion version = new DraftVersion(24, 5);
    private final ApprovalArguments args = ApprovalArguments.forDraft(2,
            DraftDetailDTO.builder().draftId(24).articleId(7).currentVersionNo(5).build()).build();

    @Test
    void executesTheRealCommandWithAnIndependentBusinessIdAndRestoresTheWorkerIdentity() {
        String operation = UUID.randomUUID().toString();
        when(workspace.bind("8", 12, delete, input.readTime())).thenReturn(args);
        when(receipts.claim("8", 12, "message")).thenReturn(operation);
        when(workspace.execute(delete.name(), "8", 12, args, null, operation, input.control())).thenAnswer(call -> {
            assertEquals("8", UserContext.getUserId());
            return new WorkspaceToolActions.Result(Map.of("status", "DELETED"), null);
        });
        var previous = UserInfo.builder().userId("different").build();
        UserContext.setUser(previous);
        try {
            var outcome = direct.execute(input, delete, version);
            assertEquals("草稿已删除。", outcome.summary());
            assertEquals(7, outcome.articleId());
            assertSame(previous, UserContext.getUser());
        } finally {
            UserContext.remove();
        }
        verify(permissions).verify("8", "full-access");
        verifyNoInteractions(approvals);
    }

    @Test
    void changedVersionOrRevokedPermissionPreventsClaimAndDispatch() {
        when(workspace.bind("8", 12, delete, input.readTime())).thenReturn(args);
        assertThrows(ApprovalConflict.class, () -> direct.execute(input, delete, new DraftVersion(24, 4)));
        when(permissions.verify("8", "full-access")).thenThrow(new IllegalArgumentException("权限已变化"));
        assertThrows(IllegalArgumentException.class, () -> direct.execute(input, delete, version));
        verify(workspace, never()).execute(any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(approvals, receipts);
    }

    @Test
    void firstDraftUsesTheCurrentPlanAndNeedsNoApprovalTicket() {
        var doc = new PlanDocumentService.Document(3, "# 文章主题\n\n## 从案例展开");
        when(workspace.currentPlan(12, "8")).thenReturn(doc);
        when(plans.requireOwnedSession(12, "8")).thenReturn(AgentSessionDO.builder().id(12).userId(8).build());
        when(drafts.generateDirect("8", 12, PlanDocumentService.forWriting(doc.markdown()), 3, null, input.control()))
                .thenReturn(DraftGenerateResponse.builder().articleId(81).versionNo(1).build());
        var result = direct.execute(input, new DraftToolCall("start_article_draft", null), null);
        assertEquals(81, result.articleId());
        assertEquals("首稿已保存为 v1。", result.summary());
        verifyNoInteractions(approvals);
    }

    @Test
    void executingWithFilesUsesTheExactSnapshotAndReturnsOnlyTheCommittedVersion() {
        var files = List.of(new ProjectFile("source.md", "私有材料"));
        var scope = new DirectTools.Input("8", 12, "with-files", null, files, input.control(), input.readTime());
        var call = new DraftToolCall(WritingTool.PROJECT_REVISION.id(), "按来源修改");
        var bound = args.toBuilder().projectFiles(files).build();
        var id = UUID.randomUUID().toString();
        when(workspace.bind("8", 12, call, input.readTime())).thenReturn(args);
        when(receipts.claim("8", 12, "with-files")).thenReturn(id);
        var saved = new ProjectCandidateConfirmation.Confirmation(24, 5, 6);
        var result = new DraftTools.ProjectOutcome(saved, "内部评审", "私有材料");
        when(workspace.execute(call.name(), "8", 12, bound, null, id, input.control()))
                .thenReturn(new WorkspaceToolActions.Result(result, null));
        var outcome = direct.execute(scope, call, version);
        assertEquals("已根据项目资料改稿并保存为 v6。", outcome.summary());
        assertEquals(7, outcome.articleId());
        assertNull(outcome.modelContext());
        verifyNoInteractions(approvals);
    }

    @Test
    void insufficientEvidenceAndUnresolvedRepairsNeverSignalThatTheCanvasWasUpdated() {
        var insufficient = new WorkspaceToolActions.Result(Map.of("saved", false, "reason", "请补充资料"), null);
        var rejected = assertThrows(IllegalArgumentException.class,
                () -> ToolConfirmation.executed(WritingTool.PROJECT_REVISION, args, insufficient, "test"));
        assertEquals("请补充资料", rejected.getMessage());
        var unresolved = new WorkspaceToolActions.Result(Map.of("status", "UNRESOLVED"), null);
        assertThrows(IllegalArgumentException.class,
                () -> ToolConfirmation.executed(WritingTool.REPAIR_FINDING, args, unresolved, "test"));
    }

    @Test
    void missingProjectFilesNeverExecuteAndManualFilesAreFrozenWithoutExposingText() {
        var call = new DraftToolCall(WritingTool.PROJECT_REVISION.id(), "根据项目修改");
        assertThrows(IllegalArgumentException.class, () -> direct.execute(input, call, version));
        verifyNoInteractions(approvals, workspace, receipts);
        var files = List.of(new ProjectFile("notes.md", "不可公开的资料"));
        var frozen = args.toBuilder().projectFiles(files).build();
        when(workspace.bind(eq("8"), eq(12), eq(call), any(LongConsumer.class))).thenReturn(args);
        when(approvals.request("8", call.name(), 12, 2, JsonUtil.getObjectMapper().valueToTree(frozen))).thenReturn("card");
        var proposal = tools.propose(call, "8", 12, version, input.readTime(), files);
        assertEquals("card", proposal.approvalId());
        assertEquals(List.of("notes.md"), proposal.projectFileNames());
        assertFalse(JsonUtil.toJsonString(proposal).contains("不可公开的资料"));
    }
}
