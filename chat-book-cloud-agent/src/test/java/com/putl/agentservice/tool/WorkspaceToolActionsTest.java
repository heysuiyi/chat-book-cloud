package com.putl.agentservice.tool;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.draft.DraftRevisionService;
import com.putl.agentservice.draft.ProjectArticleCandidate;
import com.putl.agentservice.draft.ProjectCandidateConfirmation;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.harness.ProjectReadLoop;
import com.putl.agentservice.harness.ProjectResourceReader;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;
import com.putl.agentservice.model.vo.DraftRepairResponse;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorkspaceToolActionsTest {

    private static final String APPROVAL_ID = "8970b8ab-95b8-47a1-88d8-f18fb2314ccd";

    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final DraftRevisionService drafts = mock(DraftRevisionService.class);
    private final PlanDocumentService documents = mock(PlanDocumentService.class);
    private final PlanTools planTools = new PlanTools(documents);
    private final ArticleTools articleTools = new ArticleTools(articles);
    private final ProjectCandidateConfirmation projects = mock(ProjectCandidateConfirmation.class);
    private final WorkspaceToolActions actions = new WorkspaceToolActions(plans, articles, planTools,
            new DraftTools(drafts, projects, mock(ToolApprovalService.class), planTools, mock(ToolReceipts.class)),
            articleTools);

    @ParameterizedTest
    @EnumSource(value = ProjectReadLoop.Status.class, mode = EnumSource.Mode.EXCLUDE, names = "COMPLETE")
    void incompleteProjectRevisionDoesNotSaveOrForwardRawExcerpts(ProjectReadLoop.Status status) {
        ownedSession();
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)));
        var files = List.of(new ProjectFile("private.md", "仅限取证的材料"));
        var read = new ProjectResourceReader().read(new ProjectResourceReader.ReadRequest(
                "12", files, "private.md", null, null, null));
        var preview = new ProjectArticleCandidate.Result(new ProjectReadLoop.Result(status, List.of(read)),
                List.of(), null, null, new ProjectArticleCandidate.Timings(1, null, null));
        when(projects.prepare(any())).thenReturn(new ProjectCandidateConfirmation.Preparation(null, preview));
        var args = ApprovalArguments.forDraft(2, draft(4)).instruction("根据资料修改").build();

        var result = actions.execute(WritingTool.PROJECT_REVISION.id(), "8", 12, args, files, APPROVAL_ID);

        var receipt = JsonUtil.parseTree(JsonUtil.toJsonString(result.modelResult()));
        assertEquals(status.name(), receipt.at("/collection/status").asText());
        assertFalse(receipt.path("saved").asBoolean(true));
        assertFalse(receipt.path("reason").asText().isBlank());
        assertFalse(receipt.toString().contains("private.md"));
        assertFalse(receipt.toString().contains("仅限取证的材料"));
        verify(projects, never()).confirm(any());
        verifyNoInteractions(drafts);
    }

    @Test
    void preflightMeasuresTheClientCallAndMissingBindingDoesNotReadArticle() {
        var document = new PlanDocumentService.Document(0, "");
        when(documents.current(12, "8")).thenReturn(document);
        var unbound = AgentSessionDO.builder().id(12).userId(8).build();
        var elapsed = new ArrayList<Long>();

        assertEquals(WritingResources.DraftState.UNBOUND, actions.preflight("8", unbound, null, elapsed::add).resources().draftState());
        assertEquals(0, elapsed.size());

        var deleted = draft(6);
        deleted.setStatus("DELETED");
        var unowned = draft(7);
        unowned.setUserId(9);
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)),
                CommonResult.success(draft(5)), CommonResult.success(deleted), CommonResult.success(unowned))
                .thenThrow(new IllegalArgumentException("unavailable"));
        var bound = AgentSessionDO.builder().id(12).userId(8).targetDraftId(24).build();

        var first = actions.preflight("8", bound, null, elapsed::add);
        assertEquals(WritingResources.DraftState.DRAFT, first.resources().draftState());
        assertEquals(4, first.draft().getCurrentVersionNo());
        assertEquals(5, actions.preflight("8", bound, null, elapsed::add).draft().getCurrentVersionNo());
        var removed = actions.preflight("8", bound, null, elapsed::add);
        assertEquals(WritingResources.DraftState.DELETED, removed.resources().draftState());
        assertNull(removed.draft());
        var rejected = actions.preflight("8", bound, null, elapsed::add);
        assertEquals(WritingResources.DraftState.UNAVAILABLE, rejected.resources().draftState());
        assertNull(rejected.draft());
        var failed = actions.preflight("8", bound, null, elapsed::add);
        assertEquals(WritingResources.DraftState.UNAVAILABLE, failed.resources().draftState());
        assertNull(failed.draft());
        assertEquals(5, elapsed.size());
    }

    @Test
    void preflightDoesNotOfferGenerationOrUseAReceiptForAnArticleOnlySession() {
        when(documents.current(12, "8")).thenReturn(new PlanDocumentService.Document(0, ""));
        var session = AgentSessionDO.builder().id(12).userId(8).targetArticleId(42).build();

        var result = actions.preflight("8", session, draft(4), ignored -> {});
        assertNull(result.draft());
        assertEquals(WritingResources.DraftState.UNAVAILABLE, result.resources().draftState());
        assertFalse(WritingTool.START_ARTICLE_DRAFT.isAvailable(result.resources()));
        verifyNoInteractions(articles);
    }

    @Test
    void anArticleMismatchInvalidatesBothTheReceiptAndTheFetchedDraft() {
        when(documents.current(12, "8")).thenReturn(new PlanDocumentService.Document(0, ""));
        var session = ownedSession();
        session.setTargetArticleId(43);
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)));

        var result = actions.preflight("8", session, draft(4), ignored -> {});
        assertNull(result.draft());
        assertFalse(result.reusedToolResultDraft());
        assertFalse(WritingTool.START_ARTICLE_DRAFT.isAvailable(result.resources()));
        assertThrows(IllegalArgumentException.class, () -> actions.bind("8", 12,
                new DraftToolCall(WritingTool.OPEN_DRAFT_EDITOR.id(), null), ignored -> {}));
    }

    @Test
    void preflightReusesOnlyTheReadableDraftBoundToThisOwnerAndSession() {
        when(documents.current(12, "8")).thenReturn(new PlanDocumentService.Document(0, ""));
        var session = AgentSessionDO.builder().id(12).userId(8).targetDraftId(24).build();
        var snapshot = draft(4);
        var elapsed = new ArrayList<Long>();

        var reused = actions.preflight("8", session, snapshot, elapsed::add);
        assertEquals(true, reused.reusedToolResultDraft());
        assertEquals(4, reused.draft().getCurrentVersionNo());
        assertEquals(0, elapsed.size());
        verifyNoInteractions(articles);

        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(5)));
        var differentDraft = draft(9);
        differentDraft.setDraftId(25);
        var differentOwner = draft(9);
        differentOwner.setUserId(9);
        var deleted = draft(9);
        deleted.setStatus("DELETED");

        for (var rejected : java.util.List.of(differentDraft, differentOwner, deleted)) {
            var refreshed = actions.preflight("8", session, rejected, elapsed::add);
            assertEquals(false, refreshed.reusedToolResultDraft());
            assertEquals(5, refreshed.draft().getCurrentVersionNo());
        }
        assertEquals(3, elapsed.size());
    }

    @Test
    void approvalBindsTheCurrentDraftAndRejectsAVersionChangeBeforeExecution() {
        var session = ownedSession();
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)), CommonResult.success(draft(5)));

        var args = actions.bind("8", 12, new DraftToolCall(WritingTool.REVIEW_DRAFT.id(), null), ignored -> {});

        assertEquals(4, args.draftVersion());
        assertThrows(IllegalArgumentException.class, () -> actions.execute(WritingTool.REVIEW_DRAFT.id(), "8", 12, args, null, APPROVAL_ID));
        verifyNoInteractions(drafts);
    }

    @Test
    void preciseEditRetriesAdoptionWithTheSameApprovalAndStopsAfterTheBaseChanges() {
        var session = ownedSession();
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)),
                CommonResult.success(draft(4)), CommonResult.success(draft(4)), CommonResult.success(draft(6)));
        when(articles.matchesCurrentConfirmation(24, 8, 4, 6, APPROVAL_ID)).thenReturn(CommonResult.success(false));
        var call = JsonUtil.parseObject("""
                {"name":"precise_edit_draft","originalText":"正文","replacement":"新正文"}
                """, DraftToolCall.class);
        var edit = new PreciseDraftEdit("正文", "新正文");
        var response = DraftOptimizeResponse.builder().draftId(24).baseVersionNo(4).candidateVersionNo(5).build();
        when(drafts.preciseEdit(12, 24, 4, edit, APPROVAL_ID)).thenReturn(response);

        var args = actions.bind("8", 12, call, ignored -> {});
        assertEquals(edit, args.preciseEdit());
        verifyNoInteractions(drafts);
        var adopt = new AdoptDraftVersionRequest();
        adopt.setSessionId(12);
        adopt.setDraftId(24);
        adopt.setBaseVersionNo(4);
        adopt.setVersionNo(5);
        doThrow(new IllegalStateException("采用暂时不可用")).doNothing().when(drafts).adoptVersion(adopt);

        assertThrows(IllegalStateException.class, () -> actions.execute(call.name(), "8", 12, args, null, APPROVAL_ID));
        assertEquals(response, actions.execute(call.name(), "8", 12, args, null, APPROVAL_ID).modelResult());
        assertThrows(IllegalArgumentException.class, () -> actions.execute(call.name(), "8", 12, args, null, APPROVAL_ID));
        verify(drafts, times(2)).preciseEdit(12, 24, 4, edit, APPROVAL_ID);
        verify(drafts, times(2)).adoptVersion(adopt);
    }

    @Test
    void preciseEditRecoversTheReceiptWhenAdoptionCommittedBeforeTheResponseWasLost() {
        var session = ownedSession();
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        var adopted = draft(5);
        adopted.setContent("新正文");
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)),
                CommonResult.success(draft(4)), CommonResult.success(adopted));
        when(articles.matchesCurrentConfirmation(24, 8, 4, 5, APPROVAL_ID)).thenReturn(CommonResult.success(true));
        var call = JsonUtil.parseObject("""
                {"name":"precise_edit_draft","originalText":"正文","replacement":"新正文"}
                """, DraftToolCall.class);
        var args = actions.bind("8", 12, call, ignored -> {});
        var response = DraftOptimizeResponse.builder().draftId(24).baseVersionNo(4).candidateVersionNo(5)
                .title(adopted.getTitle()).summary(adopted.getSummary()).content("新正文").build();
        when(drafts.preciseEdit(12, 24, 4, args.preciseEdit(), APPROVAL_ID)).thenReturn(response);
        var adopt = new AdoptDraftVersionRequest();
        adopt.setSessionId(12);
        adopt.setDraftId(24);
        adopt.setBaseVersionNo(4);
        adopt.setVersionNo(5);
        doThrow(new IllegalStateException("采用响应丢失")).when(drafts).adoptVersion(adopt);

        assertThrows(IllegalStateException.class, () -> actions.execute(call.name(), "8", 12, args, null, APPROVAL_ID));
        assertEquals(response, actions.execute(call.name(), "8", 12, args, null, APPROVAL_ID).modelResult());
        verify(drafts).preciseEdit(12, 24, 4, args.preciseEdit(), APPROVAL_ID);
        verify(drafts).adoptVersion(adopt);
        verify(articles).matchesCurrentConfirmation(24, 8, 4, 5, APPROVAL_ID);
    }

    @Test
    void openingTheArticleWorkspaceReturnsTheCurrentDraftWithoutInvokingWritingServices() {
        var session = ownedSession();
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        var draft = draft(4);
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft));

        var args = actions.bind("8", 12, new DraftToolCall(WritingTool.OPEN_DRAFT_EDITOR.id(), null), ignored -> {});
        var result = actions.execute(WritingTool.OPEN_DRAFT_EDITOR.id(), "8", 12, args, null, APPROVAL_ID);

        assertEquals(draft, result.editorDraft());
        assertEquals("已取得当前稿件 v4，可在画布中打开文章。", result.modelResult());
        verifyNoInteractions(drafts);
    }

    @Test
    void aStatusChangeInvalidatesAnApprovalEvenWhenTheVersionHasNotChanged() {
        var session = ownedSession();
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        var pending = draft(4);
        pending.setStatus("PENDING_REVIEW");
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)), CommonResult.success(pending));

        var args = actions.bind("8", 12, new DraftToolCall(WritingTool.DELETE_DRAFT.id(), null), ignored -> {});
        var deletion = new WorkspaceArticleCommand(42, 24, 8, 4, WorkspaceArticleCommand.Action.DELETE_DRAFT, APPROVAL_ID);
        when(articles.changeWorkspaceArticle(deletion)).thenReturn(CommonResult.error(409, "文章状态已变化"));

        assertThrows(IllegalArgumentException.class, () -> actions.execute(WritingTool.DELETE_DRAFT.id(), "8", 12, args, null, APPROVAL_ID));
        assertThrows(IllegalArgumentException.class,
                () -> actions.bind("8", 12, new DraftToolCall(WritingTool.DELETE_DRAFT.id(), null), ignored -> {}));
        verify(articles).changeWorkspaceArticle(deletion);
    }

    @Test
    void planToolsResolveBySessionWithoutLookingUpADraft() {
        var document = new PlanDocumentService.Document(2, "# 本轮计划");
        when(documents.currentInSession(12, "8")).thenReturn(new PlanDocumentService.SessionPlan(document, true));
        var tool = WritingTool.READ_WRITING_PLAN.id();

        var args = actions.bind("8", 12, new DraftToolCall(tool, null), ignored -> {});

        assertEquals(document, actions.execute(tool, "8", 12, args, null, APPROVAL_ID).modelResult());
        verifyNoInteractions(articles, drafts);
    }

    @Test
    void updatingAPlanSavesTheConfirmedMarkdownAgainstTheVersionReadByTheModel() {
        var current = new PlanDocumentService.Document(2, "# 原计划");
        var updated = new PlanDocumentService.Document(3, "# 修改后的计划");
        when(documents.currentInSession(12, "8")).thenReturn(new PlanDocumentService.SessionPlan(current, false));
        when(documents.save(12, "8", 2, updated.markdown(), APPROVAL_ID)).thenReturn(updated);
        var call = JsonUtil.parseObject("""
                {"name":"update_writing_plan","basePlanVersion":2,"markdown":"# 修改后的计划"}
                """, DraftToolCall.class);

        var args = actions.bind("8", 12, call, ignored -> {});
        verify(documents, never()).save(12, "8", 2, updated.markdown(), APPROVAL_ID);

        assertEquals(updated, actions.execute(call.name(), "8", 12, args, null, APPROVAL_ID).modelResult());
        verify(documents).save(12, "8", 2, updated.markdown(), APPROVAL_ID);
    }

    @Test
    void updatingAPlanRejectsStaleVersionsAtProposalAndExecution() {
        var v2 = new PlanDocumentService.Document(2, "# 原计划");
        var v3 = new PlanDocumentService.Document(3, "# 别处已更新");
        var newer = new PlanDocumentService.SessionPlan(v3, false);
        when(documents.currentInSession(12, "8")).thenReturn(new PlanDocumentService.SessionPlan(v2, false), newer, newer);
        var call = JsonUtil.parseObject("""
                {"name":"update_writing_plan","basePlanVersion":2,"markdown":"# 拟修改内容"}
                """, DraftToolCall.class);

        var args = actions.bind("8", 12, call, ignored -> {});

        assertThrows(IllegalArgumentException.class, () -> actions.execute(call.name(), "8", 12, args, null, APPROVAL_ID));
        assertThrows(IllegalArgumentException.class, () -> actions.bind("8", 12, call, ignored -> {}));
        verify(documents, never()).save(12, "8", 2, call.markdown(), APPROVAL_ID);
    }

    @Test
    void aNewDraftInvalidatesPendingPlanUpdatesWithoutChangingThePlanVersion() {
        var document = new PlanDocumentService.Document(2, "# 原计划");
        when(documents.currentInSession(12, "8")).thenReturn(
                new PlanDocumentService.SessionPlan(document, false), new PlanDocumentService.SessionPlan(document, true));
        var call = JsonUtil.parseObject("""
                {"name":"update_writing_plan","basePlanVersion":2,"markdown":"# 拟修改内容"}
                """, DraftToolCall.class);
        var args = actions.bind("8", 12, call, ignored -> {});

        assertThrows(IllegalArgumentException.class, () -> actions.execute(call.name(), "8", 12, args, null, APPROVAL_ID));
        verify(documents, never()).save(12, "8", 2, call.markdown(), APPROVAL_ID);
    }

    @Test
    void articleToolsPublishTheVersionFrozenAtApproval() {
        var session = ownedSession();
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        var published = draft(5);
        published.setStatus("PUBLISHED");
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)), CommonResult.success(draft(4)),
                CommonResult.success(published), CommonResult.success(published));
        var command = new WorkspaceArticleCommand(42, 24, 8, 4, WorkspaceArticleCommand.Action.PUBLISH, APPROVAL_ID);
        when(articles.changeWorkspaceArticle(command)).thenReturn(CommonResult.success("PENDING_REVIEW"));
        when(articles.findPublicationReceipt(42, 24, 8, 4, APPROVAL_ID, WorkspaceArticleCommand.Action.PUBLISH)).thenReturn(CommonResult.success("PENDING_REVIEW"));
        var tool = WritingTool.PUBLISH_DRAFT.id();

        var args = actions.bind("8", 12, new DraftToolCall(tool, null), ignored -> {});

        var receipt = Map.of("articleId", 42, "status", "PENDING_REVIEW");
        assertEquals(receipt, actions.execute(tool, "8", 12, args, null, APPROVAL_ID).modelResult());
        assertEquals(receipt, actions.recoverReceipt(tool, "8", 12, args, APPROVAL_ID).modelResult());
        assertEquals(receipt, actions.execute(tool, "8", 12, args, null, APPROVAL_ID).modelResult());
        verify(articles).changeWorkspaceArticle(command);
        verifyNoInteractions(drafts);
    }

    @Test
    void publicationRecoveryCannotSubmitANewerDraftWithoutAHistoricalReceipt() {
        ownedSession();
        var args = ApprovalArguments.forDraft(1, draft(4)).build();
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(5)));
        when(articles.findPublicationReceipt(42, 24, 8, 4, APPROVAL_ID, WorkspaceArticleCommand.Action.PUBLISH))
                .thenReturn(CommonResult.success(null));

        assertThrows(IllegalArgumentException.class,
                () -> actions.recoverReceipt(WritingTool.PUBLISH_DRAFT.id(), "8", 12, args, APPROVAL_ID));
        verify(articles, never()).changeWorkspaceArticle(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void articleToolsRecoverUnpublishWithoutRepeatingTheTransition() {
        var session = ownedSession();
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        var published = draft(4);
        published.setStatus("PUBLISHED");
        var unpublished = draft(4);
        unpublished.setStatus("UNPUBLISHED");
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(published), CommonResult.success(published),
                CommonResult.success(unpublished), CommonResult.success(unpublished));
        var action = WorkspaceArticleCommand.Action.UNPUBLISH;
        var command = new WorkspaceArticleCommand(42, 24, 8, 4, action, APPROVAL_ID);
        when(articles.changeWorkspaceArticle(command)).thenReturn(CommonResult.success("UNPUBLISHED"));
        when(articles.findPublicationReceipt(42, 24, 8, 4, APPROVAL_ID, action)).thenReturn(CommonResult.success("UNPUBLISHED"));
        var tool = WritingTool.UNPUBLISH_ARTICLE.id();
        var args = actions.bind("8", 12, new DraftToolCall(tool, null), ignored -> {});

        var receipt = Map.of("articleId", 42, "status", "UNPUBLISHED");
        assertEquals(receipt, actions.execute(tool, "8", 12, args, null, APPROVAL_ID).modelResult());
        assertEquals(receipt, actions.recoverReceipt(tool, "8", 12, args, APPROVAL_ID).modelResult());
        assertEquals(receipt, actions.execute(tool, "8", 12, args, null, APPROVAL_ID).modelResult());
        verify(articles).changeWorkspaceArticle(command);
        verifyNoInteractions(drafts);
    }

    @Test
    void repairRecoveryResumesOnlyTheAdoptionForTheBoundApproval() {
        ownedSession();
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft(4)),
                CommonResult.success(draft(4)), CommonResult.success(draft(5)));
        var args = JsonUtil.parseObject("""
                {"draftId":24,"draftVersion":4,"repair":{"sessionId":12,"draftId":24,"baseVersionNo":4,"replacement":"新正文"}}
                """, ApprovalArguments.class);
        var request = new RepairDraftRequest(12, 24, 4, null, "新正文", null, null, APPROVAL_ID);
        var result = new DraftRepairResponse(APPROVAL_ID, 24, 4, 5, "新正文", null,
                DraftRepairResponse.Verification.VERIFIED, null);
        when(drafts.repairDraft(request, StreamingControl.noop())).thenReturn(result);
        when(drafts.recoverCompletedRepair(24, 8, 4, APPROVAL_ID)).thenReturn(result);
        when(drafts.resumeRepairAdoption(24, 8, 4, APPROVAL_ID)).thenReturn(result);

        var tool = WritingTool.REPAIR_FINDING.id();
        assertEquals(result, actions.execute(tool, "8", 12, args, null, APPROVAL_ID).modelResult());
        assertEquals(result, actions.recoverReceipt(tool, "8", 12, args, APPROVAL_ID).modelResult());
        assertEquals(result, actions.execute(tool, "8", 12, args, null, APPROVAL_ID).modelResult());
        var adopt = new AdoptDraftVersionRequest();
        adopt.setSessionId(12);
        adopt.setDraftId(24);
        adopt.setBaseVersionNo(4);
        adopt.setVersionNo(5);
        verify(drafts).repairDraft(request, StreamingControl.noop());
        verify(drafts).adoptVersion(adopt);
        verify(drafts).recoverCompletedRepair(24, 8, 4, APPROVAL_ID);
        verify(drafts).resumeRepairAdoption(24, 8, 4, APPROVAL_ID);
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
