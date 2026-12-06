package com.putl.articleservice.service;

import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.TrackedRecommendationPage;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper.Explanation;
import com.putl.articleservice.mapper.HomeRecommendationMapper.ReturnedItem;
import com.putl.articleservice.mapper.HomeRecommendationMapper.Surface;
import com.putl.articleservice.model.HomeRecommendationPage;
import com.putl.articleservice.model.HomeRecommendationPage.Source;
import com.putl.articleservice.utils.PageResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleRecommendationTracking {

    private final HomeRecommendationMapper recommendations;

    public TrackedRecommendationPage recordHomePage(int pageNo, HomeRecommendationPage page) {
        var items = page.list().stream().map(article -> new ReturnedItem(article.getId(), Explanation.NONE,
                page.sources().get(article.getId()))).toList();
        var followReasons = items.stream()
                .filter(item -> item.candidateSource() == Source.FOLLOWED_AUTHOR || item.candidateSource() == Source.FOLLOWED_TOPIC)
                .collect(Collectors.toMap(ReturnedItem::articleId, ReturnedItem::candidateSource));
        UUID recommendationId = recordReturnedItems(Surface.HOME, null, pageNo, items);
        return new TrackedRecommendationPage(page.list(), page.total(), recommendationId, followReasons, page.followedTopics());
    }

    public TrackedRecommendationPage recordRelatedPage(Integer sourceArticleId, Integer pageNo,
                                                       PageResult<ArticleListVO> page) {
        var items = page.getList().stream().map(article ->
                new ReturnedItem(article.getId(), explanationFor(article), null)).toList();
        UUID recommendationId = recordReturnedItems(Surface.RELATED_ARTICLE, sourceArticleId,
                pageNo == null ? 1 : Math.max(1, pageNo), items);
        return new TrackedRecommendationPage(page.getList(), page.getTotal(), recommendationId, Map.of(), Map.of());
    }

    private UUID recordReturnedItems(Surface surface, Integer sourceArticleId, int pageNo, List<ReturnedItem> items) {
        if (items.isEmpty()) return null;
        UUID batchId = UUID.randomUUID();
        try {
            recommendations.insertReturnedItems(batchId.toString(), surface, sourceArticleId, pageNo, items);
            return batchId;
        } catch (DataAccessException error) {
            log.warn("Failed to record {} recommendation page {}, batch {}", surface, pageNo, batchId, error);
            return null;
        }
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
