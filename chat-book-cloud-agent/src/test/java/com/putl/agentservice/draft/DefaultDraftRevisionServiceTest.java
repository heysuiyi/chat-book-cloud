package com.putl.agentservice.draft;

import com.putl.agentservice.chat.ChatSceneRouter;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.runtime.WritingAgentRuntime;
import com.putl.agentservice.runtime.DraftRewriteLoop;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DefaultDraftRevisionServiceTest {

    private final ModelTaskGateway tasks = mock(ModelTaskGateway.class);
    private final DraftRewriteLoop loop = mock(DraftRewriteLoop.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final WritingPlanService plans = mock(WritingPlanService.class);
    private final WritingAgentRuntime runtime = new WritingAgentRuntime(mock(ChatSceneRouter.class), tasks, loop);
    private final DefaultDraftRevisionService service = new DefaultDraftRevisionService(runtime, tasks, plans, articles);
    private final ArticleDraftResult candidate = new ArticleDraftResult("新标题", "", "新正文");

    @BeforeEach
    void authorizeWritingSession() {
        AgentSessionDO session = AgentSessionDO.builder().id(11).userId(7).targetDraftId(24).build();
        when(plans.requireOwnedSession(eq(11), isNull())).thenReturn(session);
        when(plans.snapshot(session)).thenReturn(new WritingNotebook(NotebookMode.WRITING, 1, null));
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(DraftDetailDTO.builder()
                .draftId(24).userId(7).currentVersionNo(4).title("原标题").content("原稿正文").build()));
    }

    @Test
    void polishUsesOneModelRequestAndSavesAgainstTheLoadedVersion() {
        when(tasks.optimizeDraft(any(ModelTaskContext.class)))
                .thenReturn(new AiInvocationResult<>(candidate, 0, 0, 0, "test"));
        when(articles.createDraftVersion(any())).thenReturn(CommonResult.success(
                CreateDraftResponse.builder().draftId(24).versionNo(6).build()));

        DraftOptimizeResponse result = service.optimizeDraft(request(DraftEditMode.POLISH, 4));

        verify(tasks).optimizeDraft(any(ModelTaskContext.class));
        verifyNoInteractions(loop);
        ArgumentCaptor<CreateDraftVersionRequest> written = ArgumentCaptor.forClass(CreateDraftVersionRequest.class);
        verify(articles).createDraftVersion(written.capture());
        assertEquals(4, written.getValue().getBaseVersionNo());
        assertEquals(4, result.getBaseVersionNo());
        assertEquals(6, result.getCandidateVersionNo());
    }

    @Test
    void complexEditDelegatesToLoopAndDoesNotWriteWhenItFails() {
        when(loop.rewrite(any(), eq(4), eq("调整结构"))).thenThrow(new IllegalStateException("校验失败"));

        assertThrows(IllegalStateException.class, () -> service.optimizeDraft(request(DraftEditMode.REWRITE, 4)));

        verify(loop).rewrite(any(), eq(4), eq("调整结构"));
        verifyNoInteractions(tasks);
        verify(articles, never()).createDraftVersion(any());
    }

    @Test
    void staleRequestCannotRunTheModel() {
        assertThrows(IllegalArgumentException.class, () -> service.optimizeDraft(request(DraftEditMode.POLISH, 3)));
        verifyNoInteractions(tasks, loop);
    }

    @Test
    void propagatesArticleServiceRejectionWhenAdoptingCandidate() {
        AdoptDraftVersionRequest request = new AdoptDraftVersionRequest();
        request.setSessionId(11);
        request.setDraftId(24);
        request.setVersionNo(6);
        request.setBaseVersionNo(4);
        when(articles.adoptDraftVersion(any())).thenReturn(CommonResult.error(409, "草稿基准版本已变化"));

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> service.adoptVersion(request));

        assertEquals("草稿基准版本已变化", error.getMessage());
    }

    private OptimizeDraftRequest request(DraftEditMode mode, int baseVersion) {
        OptimizeDraftRequest request = new OptimizeDraftRequest();
        request.setSessionId(11);
        request.setDraftId(24);
        request.setBaseVersionNo(baseVersion);
        request.setInstruction("调整结构");
        request.setEditMode(mode);
        return request;
    }
}
