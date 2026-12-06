package com.putl.articleservice.service.impl;

import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftVersionAdoptRequest;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.ArticleDraftRepairRunMapper;
import com.putl.articleservice.mapper.ArticleDraftVersionMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleDraftVersionDO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DraftRevisionVersionTest {

    private final ArticleDraftMapper drafts = mock(ArticleDraftMapper.class);
    private final ArticleDraftVersionMapper versions = mock(ArticleDraftVersionMapper.class);
    private final DraftServiceImpl service = new DraftServiceImpl(drafts, versions, mock(ArticleDraftRepairRunMapper.class), mock(WorkspaceArticleProjection.class));

    @Test
    void allocatesAfterLatestCandidateButKeepsTheApprovedBase() {
        when(drafts.selectOne(any())).thenReturn(ArticleDraftDO.builder().id(10).currentVersionNo(2).build());
        when(versions.selectOne(any())).thenReturn(ArticleDraftVersionDO.builder().versionNo(5).build());
        CreateDraftVersionRequest request = new CreateDraftVersionRequest();
        request.setDraftId(10);
        request.setBaseVersionNo(2);

        assertEquals(6, service.createDraftVersion(request).getVersionNo());

        ArgumentCaptor<ArticleDraftVersionDO> saved = ArgumentCaptor.forClass(ArticleDraftVersionDO.class);
        verify(versions).insert(saved.capture());
        assertEquals(2, saved.getValue().getBaseVersionNo());
        assertEquals(0, saved.getValue().getAdopted());
    }

    @Test
    void repeatsConfirmedCandidateWithoutAnotherInsertAndRejectsChangedContent() {
        when(drafts.selectOne(any())).thenReturn(ArticleDraftDO.builder()
                .id(10).userId(7).currentVersionNo(2).build());
        var saved = ArgumentCaptor.forClass(ArticleDraftVersionDO.class);
        when(versions.insert(saved.capture())).thenReturn(1);
        when(versions.selectOne(any())).thenReturn(null, ArticleDraftVersionDO.builder().versionNo(2).build())
                .thenAnswer(ignored -> saved.getValue());
        var request = new CreateDraftVersionRequest();
        request.setDraftId(10);
        request.setUserId(7);
        request.setBaseVersionNo(2);
        request.setConfirmationId("8970b8ab-95b8-47a1-88d8-f18fb2314ccd");
        request.setSourceType("AI_EDIT");
        request.setContent("获批的正文");

        assertEquals(3, service.createDraftVersion(request).getVersionNo());
        var replay = service.createDraftVersion(request);
        assertEquals(3, replay.getVersionNo());
        assertTrue(replay.isReused());
        request.setContent("不同的正文");
        assertThrows(IllegalArgumentException.class, () -> service.createDraftVersion(request));
        verify(versions).insert(any(ArticleDraftVersionDO.class));
    }

    @Test
    void refusesStaleAdoptionWithoutChangingAnyVersion() {
        when(drafts.selectOne(any())).thenReturn(ArticleDraftDO.builder().id(10).currentVersionNo(4).build());
        when(versions.selectOne(any())).thenReturn(ArticleDraftVersionDO.builder()
                .id(100).versionNo(5).baseVersionNo(2).build());

        assertThrows(IllegalArgumentException.class, () -> service.adoptVersion(adopt(2)));

        verify(drafts).selectOne(any());
        verify(versions).selectOne(any());
        verifyNoMoreInteractions(drafts, versions);
    }

    @Test
    void repeatedAdoptionOfCurrentCandidateDoesNotRewriteDraft() {
        when(drafts.selectOne(any())).thenReturn(ArticleDraftDO.builder().id(10).currentVersionNo(5).build());
        when(versions.selectOne(any())).thenReturn(ArticleDraftVersionDO.builder()
                .id(100).versionNo(5).baseVersionNo(2).build());

        service.adoptVersion(adopt(2));

        verify(drafts).selectOne(any());
        verify(versions).selectOne(any());
        verifyNoMoreInteractions(drafts, versions);
    }

    private DraftVersionAdoptRequest adopt(int baseVersion) {
        DraftVersionAdoptRequest request = new DraftVersionAdoptRequest();
        request.setDraftId(10);
        request.setVersionNo(5);
        request.setBaseVersionNo(baseVersion);
        return request;
    }
}
