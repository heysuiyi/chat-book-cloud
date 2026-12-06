package com.putl.articleservice.service;

import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.TrackedRecommendationPage;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper.Explanation;
import com.putl.articleservice.mapper.HomeRecommendationMapper.ReturnedItem;
import com.putl.articleservice.mapper.HomeRecommendationMapper.Surface;
import com.putl.articleservice.model.HomeRecommendationPage;
import com.putl.articleservice.utils.PageResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleRecommendationTracking {

    private final HomeRecommendationMapper recommendations;

    public TrackedRecommendationPage recordHomePage(int pageNo, HomeRecommendationPage page) {
        var items = page.list().stream().map(article -> new ReturnedItem(article.getId(), Explanation.NONE,
                page.sources().get(article.getId()))).toList();
        return recordReturnedPage(Surface.HOME, null, pageNo, page.list(), page.total(), items);
    }

    public TrackedRecommendationPage recordRelatedPage(Integer sourceArticleId, Integer pageNo,
                                                       PageResult<ArticleListVO> page) {
        var items = page.getList().stream().map(article ->
                new ReturnedItem(article.getId(), explanationFor(article), null)).toList();
        return recordReturnedPage(Surface.RELATED_ARTICLE, sourceArticleId, pageNo == null ? 1 : Math.max(1, pageNo),
                page.getList(), page.getTotal(), items);
    }

    private TrackedRecommendationPage recordReturnedPage(Surface surface, Integer sourceArticleId, int pageNo,
                                                          List<ArticleListVO> articles, long total,
                                                          List<ReturnedItem> items) {
        UUID recommendationId = null;
        if (!articles.isEmpty()) {
            UUID batchId = UUID.randomUUID();
            try {
                recommendations.insertReturnedItems(batchId.toString(), surface, sourceArticleId, pageNo, items);
                recommendationId = batchId;
            } catch (DataAccessException error) {
                log.warn("Failed to record {} recommendation page {}, batch {}", surface, pageNo, batchId, error);
            }
        }
        return new TrackedRecommendationPage(articles, total, recommendationId);
    }

    private Explanation explanationFor(ArticleListVO article) {
        if (article.getMatchedTopics() == null || article.getMatchedTopics().isEmpty()) {
            return Explanation.NONE;
        }
        return article.getMatchedReaderTasks() == null || article.getMatchedReaderTasks().isEmpty()
                ? Explanation.TOPIC
                : Explanation.TOPIC_AND_TASK;
    }

    public void recordEvent(UUID recommendationId, int articleId, Event event) {
        String batchId = recommendationId.toString();
        switch (event) {
            case IMPRESSION -> recommendations.recordImpression(batchId, articleId);
            case CLICK -> recommendations.recordClick(batchId, articleId);
            case QUALIFIED_READ -> recommendations.recordQualifiedRead(batchId, articleId);
        }
    }

    public enum Event {
        IMPRESSION, CLICK, QUALIFIED_READ
    }
}
