package com.putl.articleservice.controller;

import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.MatchedReaderTaskVO;
import com.putl.articleservice.controller.vo.MatchedTopicVO;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper.Explanation;
import com.putl.articleservice.mapper.HomeRecommendationMapper.ReturnedItem;
import com.putl.articleservice.mapper.HomeRecommendationMapper.Surface;
import com.putl.articleservice.model.HomeRecommendationPage;
import com.putl.articleservice.model.HomeRecommendationPage.Source;
import com.putl.articleservice.service.ArticleListCacheService;
import com.putl.articleservice.service.ArticlePageService;
import com.putl.articleservice.service.ArticleRecommendationTracking;
import com.putl.articleservice.utils.PageResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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
                    new ArticleRecommendationTracking(trackingRows))).build();

    @Test
    void returnsBatchIdAndRecordsOnlyExplicitClientEvents() throws Exception {
        when(articles.getSystemRecommendPage(1, 15))
                .thenReturn(new HomeRecommendationPage(List.of(ArticleListVO.builder().id(42).build(),
                        ArticleListVO.builder().id(43).build(), ArticleListVO.builder().id(44).build()), 3L,
                        Map.of(42, Source.FOLLOWED_TOPIC, 43, Source.FOLLOWED_AUTHOR, 44, Source.PUBLIC),
                        Map.of(42, List.of(new MatchedTopicVO(7, "TOPIC_REDIS", "Redis")))));

        var result = mvc.perform(post("/article/systemRecommendPage").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNo\":1,\"pageSize\":15}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list[0].id").value(42))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.followReasons['42']").value("FOLLOWED_TOPIC"))
                .andExpect(jsonPath("$.data.followReasons['43']").value("FOLLOWED_AUTHOR"))
                .andExpect(jsonPath("$.data.followReasons['44']").doesNotExist())
                .andExpect(jsonPath("$.data.followedTopics['42'][0].id").value(7))
                .andExpect(jsonPath("$.data.followedTopics['42'][0].name").value("Redis"))
                .andExpect(jsonPath("$.data.followedTopics['43']").doesNotExist())
                .andExpect(jsonPath("$.data.sources").doesNotExist())
                .andExpect(jsonPath("$.data.list[0].candidateSource").doesNotExist())
                .andReturn();
        var batchId = ArgumentCaptor.forClass(String.class);
        verify(trackingRows).insertReturnedItems(batchId.capture(), eq(Surface.HOME), isNull(),
                eq(1), eq(List.of(new ReturnedItem(42, Explanation.NONE, Source.FOLLOWED_TOPIC),
                        new ReturnedItem(43, Explanation.NONE, Source.FOLLOWED_AUTHOR),
                        new ReturnedItem(44, Explanation.NONE, Source.PUBLIC))));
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
                .thenReturn(new HomeRecommendationPage(List.of(ArticleListVO.builder().id(42).build()), 1L,
                        Map.of(42, Source.PUBLIC), Map.of()));
        doThrow(new DataAccessResourceFailureException("unavailable"))
                .when(trackingRows).insertReturnedItems(anyString(), eq(Surface.HOME), isNull(),
                        eq(1), eq(List.of(new ReturnedItem(42, Explanation.NONE, Source.PUBLIC))));

        mvc.perform(post("/article/systemRecommendPage").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNo\":1,\"pageSize\":15}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list[0].id").value(42))
                .andExpect(jsonPath("$.data.followReasons").doesNotExist())
                .andExpect(jsonPath("$.data.recommendationId").doesNotExist());
    }

    @Test
    void records_related_article_positions_and_explanations_when_returning_the_batch() throws Exception {
        var topic = new MatchedTopicVO(7, "TOPIC_REDIS", "Redis");
        var task = new MatchedReaderTaskVO(8, "READER_TASK_DO", "完成操作");
        when(articles.relatedPage(50, 1, 10)).thenReturn(new PageResult<>(List.of(
                ArticleListVO.builder().id(42).matchedReaderTasks(List.of(task)).build(),
                ArticleListVO.builder().id(43).matchedTopics(List.of(topic)).build(),
                ArticleListVO.builder().id(44).matchedTopics(List.of(topic)).matchedReaderTasks(List.of(task)).build()), 3L));

        var result = mvc.perform(post("/article/relatedPage").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"articleId\":50,\"pageNo\":1,\"pageSize\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.followReasons").doesNotExist())
                .andExpect(jsonPath("$.data.followedTopics").doesNotExist())
                .andReturn();
        var batchId = ArgumentCaptor.forClass(String.class);
        verify(trackingRows).insertReturnedItems(batchId.capture(), eq(Surface.RELATED_ARTICLE), eq(50), eq(1),
                eq(List.of(new ReturnedItem(42, Explanation.NONE, null), new ReturnedItem(43, Explanation.TOPIC, null),
                        new ReturnedItem(44, Explanation.TOPIC_AND_TASK, null))));
        jsonPath("$.data.recommendationId").value(batchId.getValue()).match(result);
        mvc.perform(post("/article/relatedRecommendationEvent").param("recommendationId", batchId.getValue())
                        .param("articleId", "44").param("event", "CLICK"))
                .andExpect(status().isOk());
        verify(trackingRows).recordClick(batchId.getValue(), 44);
        mvc.perform(post("/article/relatedRecommendationEvent").param("recommendationId", batchId.getValue())
                        .param("articleId", "44").param("event", "QUALIFIED_READ"))
                .andExpect(status().isOk());
        verify(trackingRows).recordQualifiedRead(batchId.getValue(), 44);
    }

    private void recordEvent(String batchId, String event) throws Exception {
        mvc.perform(post("/article/homeRecommendationEvent").param("recommendationId", batchId)
                        .param("articleId", "42").param("event", event))
                .andExpect(status().isOk());
    }
}
