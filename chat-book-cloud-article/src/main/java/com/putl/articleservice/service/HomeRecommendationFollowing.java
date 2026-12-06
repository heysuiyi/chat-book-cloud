package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.controller.vo.MatchedTopicVO;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.dto.FollowedTopicMatch;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.userservice.api.UserClient;
import com.putl.userservice.api.dto.FollowingPage;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
public class HomeRecommendationFollowing {

    private static final int FOLLOWED_ARTICLE_SCAN_LIMIT = 30;
    private static final int FOLLOWED_AUTHOR_SLOTS = 3;
    private static final int FOLLOWED_TOPIC_SLOTS = 3;
    private static final int FOLLOWED_ARTICLE_LOOKBACK_DAYS = 14;

    private final UserClient users;
    private final ArticleMapper articles;
    @Value("${authentication.internal-secret:chat-book-cloud-internal-secret-key-2026}")
    private String internalSecret;

    public List<ArticleDO> selectFollowedTopics(String userId, LocalDateTime now) {
        if (userId == null) return List.of();

        try {
            return articles.selectFollowedTopicCandidates(Integer.parseInt(userId),
                    now.minusDays(FOLLOWED_ARTICLE_LOOKBACK_DAYS), now, FOLLOWED_TOPIC_SLOTS);
        } catch (DataAccessException | NumberFormatException error) {
            log.warn("Failed to load followed topic recommendation candidates", error);
            return List.of();
        }
    }

    public Map<Integer, List<MatchedTopicVO>> findMatchedTopics(String userId, List<Integer> articleIds) {
        try {
            return articles.selectMatchedFollowedTopics(Integer.parseInt(userId), articleIds).stream()
                    .collect(Collectors.groupingBy(FollowedTopicMatch::articleId,
                            Collectors.mapping(match -> new MatchedTopicVO(match.topicId(), match.code(), match.name()),
                                    Collectors.toList())));
        } catch (DataAccessException | NumberFormatException error) {
            log.warn("Failed to load matched topics for home recommendation explanations", error);
            return Map.of();
        }
    }

    public List<ArticleDO> selectFollowedAuthors(String userId, LocalDateTime now) {
        if (userId == null) return List.of();

        List<Integer> authorIds = followedAuthorIds(userId);
        if (authorIds.isEmpty()) return List.of();

        List<ArticleDO> recent;
        try {
            recent = articles.selectPage(new Page<ArticleDO>(1, FOLLOWED_ARTICLE_SCAN_LIMIT, false),
                    Wrappers.<ArticleDO>lambdaQuery()
                            .in(ArticleDO::getUserId, authorIds)
                            .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                            .isNull(ArticleDO::getModerationId)
                            .ge(ArticleDO::getCreateTime, now.minusDays(FOLLOWED_ARTICLE_LOOKBACK_DAYS))
                            .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId)).getRecords();
        } catch (DataAccessException error) {
            log.warn("Failed to load followed authors' recommendation candidates", error);
            return List.of();
        }

        var candidates = new ArrayList<ArticleDO>(FOLLOWED_AUTHOR_SLOTS);
        var includedAuthors = new HashSet<Integer>();
        for (ArticleDO article : recent) {
            if (includedAuthors.add(article.getUserId())) {
                candidates.add(article);
                if (candidates.size() == FOLLOWED_AUTHOR_SLOTS) break;
            }
        }
        return candidates;
    }

    private List<Integer> followedAuthorIds(String userId) {
        try {
            String signature = InternalTokenUtil.generateSignature(userId + "::null", internalSecret);
            var result = users.getFollowingFirstPage(userId, signature);
            if (result == null || !result.isSuccess() || result.getData() == null || result.getData().items() == null) {
                return List.of();
            }
            return result.getData().items().stream().map(FollowingPage.Item::userId)
                    .filter(Objects::nonNull).distinct().toList();
        } catch (RuntimeException error) {
            log.warn("Failed to load following signal for home recommendations", error);
            return List.of();
        }
    }
}
