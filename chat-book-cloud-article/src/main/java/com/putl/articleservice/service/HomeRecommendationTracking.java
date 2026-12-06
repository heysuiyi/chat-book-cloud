package com.putl.articleservice.service;

import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.HomeRecommendationPage;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.utils.PageResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class HomeRecommendationTracking {

    private final HomeRecommendationMapper recommendations;

    public HomeRecommendationPage recordReturnedPage(int pageNo, PageResult<ArticleListVO> page) {
        var articles = page.getList();
        UUID recommendationId = null;
        if (!articles.isEmpty()) {
            UUID batchId = UUID.randomUUID();
            try {
                recommendations.insertReturnedItems(batchId.toString(), pageNo,
                        articles.stream().map(ArticleListVO::getId).toList());
                recommendationId = batchId;
            } catch (DataAccessException error) {
                log.warn("Failed to record home recommendation page {}, batch {}", pageNo, batchId, error);
            }
        }
        return new HomeRecommendationPage(articles, page.getTotal(), recommendationId);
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
