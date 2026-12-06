package com.putl.articleservice.model;

import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.MatchedTopicVO;

import java.util.List;
import java.util.Map;

public record HomeRecommendationPage(List<ArticleListVO> list, long total, Map<Integer, Source> sources,
                                     Map<Integer, List<MatchedTopicVO>> followedTopics) {

    public enum Source {
        PUBLIC, FOLLOWED_AUTHOR, FOLLOWED_TOPIC
    }
}
