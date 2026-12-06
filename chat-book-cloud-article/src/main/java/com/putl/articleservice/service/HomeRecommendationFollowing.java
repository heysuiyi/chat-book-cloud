package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.mapper.ArticleMapper;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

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

    public List<ArticleDO> includeFollowedTopics(List<ArticleDO> baseline, String userId, int candidateLimit,
                                                 LocalDateTime now) {
        if (userId == null) return baseline;

        List<ArticleDO> recent;
        try {
            recent = articles.selectFollowedTopicCandidates(Integer.parseInt(userId),
                    now.minusDays(FOLLOWED_ARTICLE_LOOKBACK_DAYS), now, FOLLOWED_TOPIC_SLOTS);
        } catch (DataAccessException | NumberFormatException error) {
            log.warn("Failed to load followed topic recommendation candidates", error);
            return baseline;
        }
        if (recent.isEmpty()) return baseline;

        var candidates = new LinkedHashMap<Integer, ArticleDO>();
        recent.forEach(article -> candidates.put(article.getId(), article));
        return appendBaseline(candidates, baseline, candidateLimit);
    }

    public List<ArticleDO> includeFollowedAuthors(List<ArticleDO> baseline, String userId, int candidateLimit,
                                                  LocalDateTime now) {
        if (userId == null) return baseline;

        List<Integer> authorIds = followedAuthorIds(userId);
        if (authorIds.isEmpty()) return baseline;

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
            return baseline;
        }

        var candidates = new LinkedHashMap<Integer, ArticleDO>();
        var includedAuthors = new HashSet<Integer>();
        for (ArticleDO article : recent) {
            if (includedAuthors.add(article.getUserId())) {
                candidates.put(article.getId(), article);
                if (candidates.size() == FOLLOWED_AUTHOR_SLOTS) break;
            }
        }
        return appendBaseline(candidates, baseline, candidateLimit);
    }

    private List<ArticleDO> appendBaseline(LinkedHashMap<Integer, ArticleDO> candidates, List<ArticleDO> baseline,
                                           int candidateLimit) {
        baseline.forEach(article -> candidates.putIfAbsent(article.getId(), article));
        return candidates.values().stream().limit(candidateLimit).toList();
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
