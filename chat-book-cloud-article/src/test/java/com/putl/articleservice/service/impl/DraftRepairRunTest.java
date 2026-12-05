package com.putl.articleservice.service.impl;

import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftRepairRunResult;
import com.putl.articleservice.api.dto.FinishDraftRepairRequest;
import com.putl.articleservice.api.dto.StartDraftRepairRequest;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.ArticleDraftRepairRunMapper;
import com.putl.articleservice.mapper.ArticleDraftVersionMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleDraftRepairRunDO;
import com.putl.articleservice.mapper.entity.ArticleDraftVersionDO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DraftRepairRunTest {

    private static final String OPERATION = "454e4000-abcd-4622-b237-8f0a0a25a222";
    private static final String INPUT = "{\"replacement\":\"修正版\"}";
    private final ArticleDraftMapper drafts = mock(ArticleDraftMapper.class);
    private final ArticleDraftVersionMapper versions = mock(ArticleDraftVersionMapper.class);
    private final ArticleDraftRepairRunMapper runs = mock(ArticleDraftRepairRunMapper.class);
    private final DraftServiceImpl service = new DraftServiceImpl(drafts, versions, runs, mock(WorkspaceArticleProjection.class));

    @Test
    void resumesAnUnfinishedRunWithoutInsertingAnotherCheckpoint() {
        when(drafts.selectOne(any())).thenReturn(draftAt(2));
        var request = new StartDraftRepairRequest(10, 2, OPERATION, INPUT);
        assertEquals(new DraftRepairRunResult(null, null), service.startDraftRepair(request));
        var inserted = ArgumentCaptor.forClass(ArticleDraftRepairRunDO.class);
        verify(runs).insert(inserted.capture());
        assertEquals(INPUT, inserted.getValue().getInputJson());
        when(runs.selectOne(any())).thenReturn(inserted.getValue());

        assertEquals(new DraftRepairRunResult(null, null), new DraftServiceImpl(drafts, versions, runs, mock(WorkspaceArticleProjection.class)).startDraftRepair(request));
        verify(runs).insert(any(ArticleDraftRepairRunDO.class));
        verifyNoInteractions(versions);
    }

    @Test
    void finalizesOnceAndReturnsTheCommittedCandidateAfterTheBaseAdvances() {
        ArticleDraftDO draft = draftAt(2);
        when(drafts.selectOne(any())).thenReturn(draft);
        when(runs.selectOne(any())).thenReturn(pending());
        when(versions.selectOne(any())).thenReturn(ArticleDraftVersionDO.builder().versionNo(5).build());
        when(runs.updateById(any(ArticleDraftRepairRunDO.class))).thenReturn(1);
        CreateDraftVersionRequest candidate = new CreateDraftVersionRequest();
        candidate.setDraftId(10);
        candidate.setBaseVersionNo(2);
        candidate.setContent("修正版");
        String result = "{\"status\":\"VERIFIED\"}";

        assertEquals(new DraftRepairRunResult(result, 6),
                service.finishDraftRepair(new FinishDraftRepairRequest(10, OPERATION, result, candidate)));
        draft.setCurrentVersionNo(7);
        assertEquals(new DraftRepairRunResult(result, 6),
                service.startDraftRepair(new StartDraftRepairRequest(10, 2, OPERATION, INPUT)));
        assertEquals(new DraftRepairRunResult(result, 6),
                service.finishDraftRepair(new FinishDraftRepairRequest(10, OPERATION, "{}", candidate)));

        verify(versions).insert(any(ArticleDraftVersionDO.class));
        verify(runs).updateById(any(ArticleDraftRepairRunDO.class));
    }

    @Test
    void savesAnUnresolvedPreviewWithoutCreatingACandidate() {
        when(drafts.selectOne(any())).thenReturn(draftAt(2));
        when(runs.selectOne(any())).thenReturn(pending());
        when(runs.updateById(any(ArticleDraftRepairRunDO.class))).thenReturn(1);
        String result = "{\"status\":\"UNRESOLVED\"}";

        assertEquals(new DraftRepairRunResult(result, null),
                service.finishDraftRepair(new FinishDraftRepairRequest(10, OPERATION, result, null)));
        assertEquals(new DraftRepairRunResult(result, null),
                service.startDraftRepair(new StartDraftRepairRequest(10, 2, OPERATION, INPUT)));
        verifyNoInteractions(versions);
    }

    @Test
    void rejectsAStalePendingRunAndAReusedOperationWithDifferentInput() {
        when(drafts.selectOne(any())).thenReturn(draftAt(3));
        when(runs.selectOne(any())).thenReturn(pending());

        assertThrows(IllegalArgumentException.class,
                () -> service.startDraftRepair(new StartDraftRepairRequest(10, 2, OPERATION, "{}")));
        assertThrows(IllegalArgumentException.class,
                () -> service.startDraftRepair(new StartDraftRepairRequest(10, 2, OPERATION, INPUT)));
        assertThrows(IllegalArgumentException.class,
                () -> service.finishDraftRepair(new FinishDraftRepairRequest(10, OPERATION, "{}", null)));
        verify(runs, never()).updateById(any(ArticleDraftRepairRunDO.class));
        verifyNoInteractions(versions);
    }

    private ArticleDraftDO draftAt(int version) {
        return ArticleDraftDO.builder().id(10).currentVersionNo(version).build();
    }

    private ArticleDraftRepairRunDO pending() {
        var run = new ArticleDraftRepairRunDO();
        run.setId(1L);
        run.setDraftId(10);
        run.setBaseVersionNo(2);
        run.setOperationId(OPERATION);
        run.setInputJson(INPUT);
        return run;
    }
}
