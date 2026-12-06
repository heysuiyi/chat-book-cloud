package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.userservice.api.UserClient;
import com.putl.userservice.api.dto.FollowingPage;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HomeRecommendationFollowingTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 6, 16, 0);
    private static final String TEST_SECRET = "following-test-secret";
    private final UserClient users = mock(UserClient.class);
    private final ArticleMapper articles = mock(ArticleMapper.class);
    private final HomeRecommendationFollowing following = new HomeRecommendationFollowing(users, articles);

    @BeforeEach
    void configureSignature() {
        ReflectionTestUtils.setField(following, "internalSecret", TEST_SECRET);
    }

    @Test
    void recalls_other_public_articles_once_per_followed_author() throws Exception {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), ArticleDO.class);
        var relationPage = new ObjectMapper().readValue("""
                {"items":[{"userId":10,"username":"first","following":true},
                          {"userId":20},{"userId":30},{"userId":40}],"nextCursor":100}
                """, FollowingPage.class);
        when(users.getFollowingFirstPage("7", signature())).thenReturn(CommonResult.success(relationPage));
        when(articles.selectPage(any(Page.class), any(Wrapper.class))).thenAnswer(call -> {
            Page<ArticleDO> candidates = call.getArgument(0);
            LambdaQueryWrapper<?> criteria = call.getArgument(1);
            assertThat(candidates.getSize()).isEqualTo(30L);
            assertThat(candidates.searchCount()).isFalse();
            assertThat(criteria.getSqlSegment()).contains("user_id IN", "status =", "moderation_id IS NULL",
                    "create_time >=", "create_time DESC", "id DESC");
            assertThat(criteria.getParamNameValuePairs().values())
                    .contains(10, 20, 30, 40, ArticleStatus.PUBLISHED, NOW.minusDays(14));
            candidates.setRecords(List.of(article(101, 10), article(99, 10), article(95, 20),
                    article(94, 30), article(93, 40)));
            return candidates;
        });

        var baseline = List.of(article(120, 50), article(101, 10), article(118, 60));
        assertThat(following.includeFollowedAuthors(baseline, "7", 4, NOW)).extracting(ArticleDO::getId)
                .containsExactly(101, 95, 94, 120);
    }

    @Test
    void skips_relationships_for_guests() {
        var baseline = List.of(article(120, 50));
        assertThat(following.includeFollowedTopics(baseline, null, 150, NOW)).isSameAs(baseline);
        assertThat(following.includeFollowedAuthors(baseline, null, 150, NOW)).isSameAs(baseline);
        verifyNoInteractions(users, articles);
    }

    @Test
    void serves_the_baseline_when_the_relationship_service_is_unavailable_or_empty() {
        var baseline = List.of(article(120, 50));
        when(users.getFollowingFirstPage("7", signature())).thenReturn(
                CommonResult.error(503, "unavailable"), CommonResult.success(new FollowingPage(List.of())));
        assertThat(following.includeFollowedAuthors(baseline, "7", 150, NOW)).isSameAs(baseline);
        assertThat(following.includeFollowedAuthors(baseline, "7", 150, NOW)).isSameAs(baseline);
        verifyNoInteractions(articles);
    }

    @Test
    void includes_recent_followed_topics_once_and_preserves_the_candidate_limit() {
        var baseline = List.of(article(120, 50), article(101, 10), article(118, 60));
        when(articles.selectFollowedTopicCandidates(7, NOW.minusDays(14), NOW, 3))
                .thenReturn(List.of(article(101, 10), article(95, 20), article(94, 30)));

        assertThat(following.includeFollowedTopics(baseline, "7", 4, NOW)).extracting(ArticleDO::getId)
                .containsExactly(101, 95, 94, 120);
        verifyNoInteractions(users);
    }

    @Test
    void keeps_public_candidates_when_topic_storage_is_unavailable_or_matches_are_empty() {
        var baseline = List.of(article(120, 50));
        when(articles.selectFollowedTopicCandidates(7, NOW.minusDays(14), NOW, 3))
                .thenThrow(new DataAccessResourceFailureException("unavailable"))
                .thenReturn(List.of());

        assertThat(following.includeFollowedTopics(baseline, "7", 150, NOW)).isSameAs(baseline);
        assertThat(following.includeFollowedTopics(baseline, "7", 150, NOW)).isSameAs(baseline);
    }

    private String signature() {
        return InternalTokenUtil.generateSignature("7::null", TEST_SECRET);
    }

    private ArticleDO article(int id, int authorId) {
        return ArticleDO.builder().id(id).userId(authorId).build();
    }
}
