package com.putl.articleservice.service.impl;

import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.ArticleDraftRepairRunMapper;
import com.putl.articleservice.mapper.ArticleDraftVersionMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleDO;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DraftPlanIdempotencyTest {

    @Test
    void duplicateSubmissionReusesTheCommittedDraft() {
        ArticleDraftMapper drafts = mock(ArticleDraftMapper.class);
        ArticleDraftVersionMapper versions = mock(ArticleDraftVersionMapper.class);
        var projection = mock(WorkspaceArticleProjection.class);
        when(projection.find(41)).thenReturn(ArticleDO.builder().id(93).workspaceDraftId(41).build());
        ArticleDraftDO existing = ArticleDraftDO.builder().id(41).currentVersionNo(1).build();
        when(drafts.selectOne(any())).thenReturn(null, existing);
        when(drafts.insert(any(ArticleDraftDO.class))).thenThrow(new DuplicateKeyException("same plan"));
        CreateDraftRequest request = new CreateDraftRequest();
        request.setUserId(3);
        request.setSourceSessionId(5);
        request.setSourcePlanVersion(2);

        CreateDraftResponse result = new DraftServiceImpl(drafts, versions, mock(ArticleDraftRepairRunMapper.class), projection)
                .createDraft(request);

        assertEquals(41, result.getDraftId());
        assertEquals(93, result.getArticleId());
        assertTrue(result.isReused());
        verifyNoInteractions(versions);
    }
}
