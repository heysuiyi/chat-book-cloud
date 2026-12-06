package com.putl.articleservice.service;

import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper.ArticleImpressions;
import com.putl.articleservice.mapper.entity.ArticleDO;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HomeRecommendationDiscoveryTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 6, 15, 0);
    private final HomeRecommendationMapper recommendations = mock(HomeRecommendationMapper.class);
    private final HomeRecommendationDiscovery discovery = new HomeRecommendationDiscovery(recommendations);

    @Test
    void gives_fixed_slots_to_recent_items_with_the_fewest_visible_impressions() {
        var page = List.of(article(1, 0), article(2, 0), article(3, 8), article(4, 7),
                article(5, 0), article(6, 0), article(7, 0), article(8, 0));
        when(recommendations.countVisibleImpressions(List.of(2, 4, 5, 6, 7, 8), NOW.minusDays(7)))
                .thenReturn(List.of(new ArticleImpressions(2, 10), new ArticleImpressions(4, 1),
                        new ArticleImpressions(5, 8), new ArticleImpressions(6, 2), new ArticleImpressions(7, 10)));

        assertThat(discovery.prioritizeUnderexposed(page, NOW)).extracting(ArticleDO::getId)
                .containsExactly(1, 8, 2, 3, 5, 6, 4, 7);
    }

    @Test
    void prioritizes_one_candidate_on_a_partial_page_and_keeps_the_existing_lead() {
        var page = List.of(article(1, 0), article(2, 0), article(3, 0), article(4, 0));
        when(recommendations.countVisibleImpressions(List.of(2, 3, 4), NOW.minusDays(7)))
                .thenReturn(List.of(new ArticleImpressions(2, 10)));

        assertThat(discovery.prioritizeUnderexposed(page, NOW)).extracting(ArticleDO::getId)
                .containsExactly(1, 3, 2, 4);
    }

    @Test
    void avoids_a_lookup_when_no_other_item_is_recent() {
        var page = List.of(article(1, 0), article(2, 8));
        assertThat(discovery.prioritizeUnderexposed(page, NOW)).containsExactlyElementsOf(page);
        verifyNoInteractions(recommendations);
    }

    @Test
    void uses_first_publication_for_old_drafts_and_keeps_republished_works_outside_the_window() {
        var firstPublication = ArticleDO.builder().id(3).createTime(NOW.minusDays(30))
                .firstPublishedAt(NOW.minusDays(1)).build();
        var republished = ArticleDO.builder().id(2).createTime(NOW.minusDays(30)).updateTime(NOW)
                .firstPublishedAt(NOW.minusDays(8)).build();
        var page = List.of(article(1, 0), republished, firstPublication, article(4, 1));
        when(recommendations.countVisibleImpressions(List.of(3, 4), NOW.minusDays(7))).thenReturn(List.of());

        assertThat(discovery.prioritizeUnderexposed(page, NOW)).extracting(ArticleDO::getId)
                .containsExactly(1, 3, 2, 4);
    }

    @Test
    void falls_back_to_the_existing_order_when_impressions_are_unavailable() {
        var page = List.of(article(1, 0), article(2, 1));
        when(recommendations.countVisibleImpressions(List.of(2), NOW.minusDays(7)))
                .thenThrow(new DataAccessResourceFailureException("unavailable"));

        assertThat(discovery.prioritizeUnderexposed(page, NOW)).containsExactlyElementsOf(page);
    }

    private ArticleDO article(int id, long daysAgo) {
        return ArticleDO.builder().id(id).createTime(NOW.minusDays(daysAgo)).build();
    }
}
