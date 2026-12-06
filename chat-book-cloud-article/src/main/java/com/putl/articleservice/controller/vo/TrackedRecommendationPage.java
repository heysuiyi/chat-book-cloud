package com.putl.articleservice.controller.vo;

import java.util.List;
import java.util.UUID;

public record TrackedRecommendationPage(List<ArticleListVO> list, long total, UUID recommendationId) {
}
