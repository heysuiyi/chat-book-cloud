package com.putl.articleservice.controller;

import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.service.ArticleListCacheService;
import com.putl.articleservice.service.ArticlePageService;
import com.putl.articleservice.service.HomeRecommendationTracking;
import com.putl.articleservice.utils.PageResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HomeRecommendationControllerTest {

    private final ArticlePageService articles = mock(ArticlePageService.class);
    private final HomeRecommendationMapper trackingRows = mock(HomeRecommendationMapper.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new ArticlePageController(articles, mock(ArticleListCacheService.class),
                    new HomeRecommendationTracking(trackingRows))).build();

    @Test
    void returnsBatchIdAndRecordsOnlyExplicitClientEvents() throws Exception {
        when(articles.getSystemRecommendPage(1, 15))
                .thenReturn(new PageResult<>(List.of(ArticleListVO.builder().id(42).build()), 1L));

        var result = mvc.perform(post("/article/systemRecommendPage").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNo\":1,\"pageSize\":15}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list[0].id").value(42))
                .andExpect(jsonPath("$.data.total").value(1))
                .andReturn();
        var batchId = ArgumentCaptor.forClass(String.class);
        verify(trackingRows).insertReturnedItems(batchId.capture(), eq(1), eq(List.of(42)));
        jsonPath("$.data.recommendationId").value(batchId.getValue()).match(result);
        verifyNoMoreInteractions(trackingRows);

        recordEvent(batchId.getValue(), "CLICK");
        recordEvent(batchId.getValue(), "IMPRESSION");
        recordEvent(batchId.getValue(), "QUALIFIED_READ");
        mvc.perform(post("/article/homeRecommendationEvent").param("recommendationId", "invalid")
                        .param("articleId", "42").param("event", "CLICK"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/article/homeRecommendationEvent").param("recommendationId", batchId.getValue())
                        .param("articleId", "0").param("event", "CLICK"))
                .andExpect(status().isBadRequest());
        verify(trackingRows).recordClick(batchId.getValue(), 42);
        verify(trackingRows).recordImpression(batchId.getValue(), 42);
        verify(trackingRows).recordQualifiedRead(batchId.getValue(), 42);
        verifyNoMoreInteractions(trackingRows);
    }

    @Test
    void keepsRecommendationsAvailableWhenTrackingStorageFails() throws Exception {
        when(articles.getSystemRecommendPage(1, 15))
                .thenReturn(new PageResult<>(List.of(ArticleListVO.builder().id(42).build()), 1L));
        doThrow(new DataAccessResourceFailureException("unavailable"))
                .when(trackingRows).insertReturnedItems(anyString(), eq(1), eq(List.of(42)));

        mvc.perform(post("/article/systemRecommendPage").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNo\":1,\"pageSize\":15}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list[0].id").value(42))
                .andExpect(jsonPath("$.data.recommendationId").doesNotExist());
    }

    private void recordEvent(String batchId, String event) throws Exception {
        mvc.perform(post("/article/homeRecommendationEvent").param("recommendationId", batchId)
                        .param("articleId", "42").param("event", event))
                .andExpect(status().isOk());
    }
}
