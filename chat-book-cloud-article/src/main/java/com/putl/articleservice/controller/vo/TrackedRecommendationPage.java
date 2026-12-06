package com.putl.articleservice.controller.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.putl.articleservice.model.HomeRecommendationPage.Source;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record TrackedRecommendationPage(List<ArticleListVO> list, long total, UUID recommendationId,
                                        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<Integer, Source> followReasons,
                                        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<Integer, List<MatchedTopicVO>> followedTopics) {
}
