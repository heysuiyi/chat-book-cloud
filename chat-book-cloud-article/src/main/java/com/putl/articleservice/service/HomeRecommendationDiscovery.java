package com.putl.articleservice.service;

import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper.ArticleImpressions;
import com.putl.articleservice.mapper.entity.ArticleDO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class HomeRecommendationDiscovery {

    private static final long DISCOVERY_WINDOW_DAYS = 7;
    private static final long MINIMUM_IMPRESSIONS = 10;
    private static final int SLOTS_PER_GROUP = 5;
    private static final int DISCOVERY_POSITION_IN_GROUP = 2;

    private final HomeRecommendationMapper recommendations;

    public List<ArticleDO> prioritizeUnderexposed(List<ArticleDO> page, LocalDateTime now) {
        LocalDateTime since = now.minusDays(DISCOVERY_WINDOW_DAYS);
        List<ArticleDO> eligible = page.stream()
                .skip(1)
                .filter(article -> {
                    LocalDateTime publishedAt = article.getFirstPublishedAt() != null
                            ? article.getFirstPublishedAt() : article.getCreateTime();
                    return publishedAt != null && !publishedAt.isBefore(since) && !publishedAt.isAfter(now);
                })
                .toList();
        if (eligible.isEmpty()) {
            return page;
        }

        Map<Integer, Long> impressions;
        try {
            impressions = recommendations.countVisibleImpressions(
                            eligible.stream().map(ArticleDO::getId).toList(), since).stream()
                    .collect(Collectors.toMap(ArticleImpressions::articleId, ArticleImpressions::impressionCount));
        } catch (DataAccessException error) {
            log.warn("Home recommendation impressions unavailable", error);
            return page;
        }

        int discoverySlots = (page.size() + SLOTS_PER_GROUP - DISCOVERY_POSITION_IN_GROUP) / SLOTS_PER_GROUP;
        List<ArticleDO> discoveries = eligible.stream()
                .filter(article -> impressions.getOrDefault(article.getId(), 0L) < MINIMUM_IMPRESSIONS)
                .sorted(Comparator.comparingLong(article -> impressions.getOrDefault(article.getId(), 0L)))
                .limit(discoverySlots)
                .toList();
        return fillDiscoverySlots(page, discoveries);
    }

    private List<ArticleDO> fillDiscoverySlots(List<ArticleDO> page, List<ArticleDO> discoveries) {
        if (discoveries.isEmpty()) {
            return page;
        }
        var discoveryIds = discoveries.stream().map(ArticleDO::getId).collect(Collectors.toSet());
        var discoveriesRemaining = new ArrayDeque<>(discoveries);
        var baselineRemaining = page.stream().filter(article -> !discoveryIds.contains(article.getId())).iterator();
        List<ArticleDO> rankedPage = new ArrayList<>(page.size());
        for (int position = 1; position <= page.size(); position++) {
            if (position % SLOTS_PER_GROUP == DISCOVERY_POSITION_IN_GROUP && !discoveriesRemaining.isEmpty()) {
                rankedPage.add(discoveriesRemaining.removeFirst());
            } else {
                rankedPage.add(baselineRemaining.next());
            }
        }
        return rankedPage;
    }
}
