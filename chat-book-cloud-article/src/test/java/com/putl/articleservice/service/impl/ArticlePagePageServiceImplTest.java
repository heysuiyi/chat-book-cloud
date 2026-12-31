package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.putl.articleservice.controller.dto.AdminArticlePageRequestDTO;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.MatchedTopicVO;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper.ArticleImpressions;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.model.HomeRecommendationPage.Source;
import com.putl.articleservice.service.AuthorTagService;
import com.putl.articleservice.service.ArticleModerationService;
import com.putl.articleservice.service.HomeRecommendationDiscovery;
import com.putl.articleservice.service.HomeRecommendationFollowing;
import com.putl.articleservice.service.SystemTagService;
import com.putl.articleservice.utils.PageResult;
import com.putl.interactionservice.api.InteractionClient;
import com.putl.userservice.api.UserClient;
import com.putl.userservice.api.dto.UserResult;
import com.putl.interactionservice.api.dto.UserFootListVO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ArticlePagePageServiceImplTest {

    private static final String ENV = "dev";
    private static final String HOT_ALL_KEY = "cbc:dev:interaction:hot:all";
    private static final String HOT_DAY_KEY = "cbc:dev:interaction:hot:day:" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);

    @Mock
    private ArticleMapper articleMapper;

    @Mock
    private HomeRecommendationMapper homeRecommendationMapper;

    @Mock
    private HomeRecommendationFollowing homeRecommendationFollowing;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ZSetOperations<String, Object> zSetOperations;

    @Mock
    private InteractionClient interactionClient;

    private ArticlePagePageServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new ArticlePagePageServiceImpl());
        ReflectionTestUtils.setField(service, "articleMapper", articleMapper);
        ReflectionTestUtils.setField(service, "homeRecommendationDiscovery",
                new HomeRecommendationDiscovery(homeRecommendationMapper));
        ReflectionTestUtils.setField(service, "homeRecommendationFollowing", homeRecommendationFollowing);
        ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
        ReflectionTestUtils.setField(service, "interactionClient", interactionClient);
        ReflectionTestUtils.setField(service, "env", ENV);
        ReflectionTestUtils.setField(service, "listAssembler", new ArticleListAssembler(
                mock(UserClient.class), interactionClient, mock(AuthorTagService.class), mock(SystemTagService.class)));

        lenient().when(redisTemplate.opsForZSet()).thenReturn(zSetOperations);
    }

    @Test
    void selectIdsQueriesOnlyPublishedArticles() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), ArticleDO.class);
        when(articleMapper.selectList(any(Wrapper.class))).thenAnswer(call -> {
            LambdaQueryWrapper<?> query = call.getArgument(0);
            assertThat(query.getSqlSegment()).contains("status =", "moderation_id IS NULL");
            assertThat(query.getParamNameValuePairs().values()).contains(ArticleStatus.PUBLISHED);
            return List.of();
        });

        assertThat(service.selectIds(List.of(13, 17))).isEmpty();
        verify(articleMapper).selectList(any(Wrapper.class));
    }

    @Test
    void publicPagesFilterBeforeSortingByDateAndId() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), ArticleDO.class);
        when(articleMapper.selectCustomizePage(any(), any())).thenAnswer(call -> {
            LambdaQueryWrapper<?> query = call.getArgument(1);
            assertThat(query.getSqlSegment()).contains("status =", "moderation_id IS NULL",
                    "ORDER BY create_time DESC,id DESC");
            assertThat(query.getParamNameValuePairs().values()).contains(ArticleStatus.PUBLISHED);
            return PageResult.empty();
        });

        service.getCategoryPage(1, 10, 17);
        service.getContentTypePage(1, 10, 1);
        service.getUserArticlePage(1, 10, 8);
        service.getPersonalRecommendPage(1, 10);
        service.getNewPage(1, 10);
        verify(articleMapper, times(5)).selectCustomizePage(any(), any());
    }

    @Test
    void managedPublishedFilterAppliesToTheCurrentAuthorBeforePagination() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), ArticleDO.class);
        ReflectionTestUtils.setField(service, "moderation", mock(ArticleModerationService.class));
        when(articleMapper.selectCustomizePage(any(), any())).thenAnswer(call -> {
            LambdaQueryWrapper<?> query = call.getArgument(1);
            assertThat(query.getSqlSegment()).contains("user_id =", "status =", "moderation_id IS NULL", "ORDER BY update_time DESC");
            assertThat(query.getParamNameValuePairs().values()).containsExactlyInAnyOrder(42, ArticleStatus.PUBLISHED);
            return PageResult.empty();
        });

        service.getManagedArticlePage(2, 10, 42, 2);
        verify(articleMapper).selectCustomizePage(any(), any());
    }

    @Test
    void managedStatusCannotIncludeDraftsOrDeletedArticles() {
        for (int status : List.of(-1, 0, 99)) {
            assertThatThrownBy(() -> service.getManagedArticlePage(1, 10, 42, status))
                    .hasMessageContaining("无效的文章管理状态");
        }
        verifyNoInteractions(articleMapper);
    }

    @Test
    void unknownAdminStatusDoesNotDropTheStatusFilter() {
        var request = AdminArticlePageRequestDTO.builder().pageNo(1).pageSize(10).status(99).build();
        assertThatThrownBy(() -> service.getAdminFullPage(request)).hasMessageContaining("无效的文章管理状态");
        verifyNoInteractions(articleMapper);
    }

    @Test
    void adminArticleLookupUsesAnExactIdTogetherWithTheRequestedStatus() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), ArticleDO.class);
        ReflectionTestUtils.setField(service, "moderation", mock(ArticleModerationService.class));
        when(articleMapper.selectCustomizePage(any(), any())).thenAnswer(call -> {
            LambdaQueryWrapper<?> query = call.getArgument(1);
            assertThat(query.getSqlSegment()).contains("id = ", "status = ").doesNotContain("LIKE");
            assertThat(query.getParamNameValuePairs().values()).containsExactlyInAnyOrder(42, ArticleStatus.PENDING_REVIEW);
            return PageResult.empty();
        });

        var request = AdminArticlePageRequestDTO.builder().pageNo(1).pageSize(1).articleId(42).status(1).build();
        assertThat(service.getAdminFullPage(request).getList()).isEmpty();
    }

    @Test
    void systemRecommendationsInterleavePublicCategoriesBeforePaging() {
        when(articleMapper.selectHomeRecommendationCandidates(null, 150)).thenReturn(List.of(
                recommendedArticle(5, 1), recommendedArticle(4, 1), recommendedArticle(3, 2),
                recommendedArticle(2, null), recommendedArticle(1, 2)));

        var firstPage = service.getSystemRecommendPage(1, 3);
        var secondPage = service.getSystemRecommendPage(2, 3);
        var outOfRange = service.getSystemRecommendPage(Integer.MAX_VALUE, 100);

        assertThat(firstPage.list()).extracting(ArticleListVO::getId).containsExactly(5, 3, 2);
        assertThat(secondPage.list()).extracting(ArticleListVO::getId).containsExactly(4, 1);
        assertThat(firstPage.sources()).containsEntry(5, Source.PUBLIC);
        assertThat(firstPage.total()).isEqualTo(5L);
        assertThat(secondPage.total()).isEqualTo(5L);
        assertThat(outOfRange.list()).isEmpty();
        assertThat(outOfRange.total()).isEqualTo(5L);
        verifyNoInteractions(homeRecommendationFollowing);
    }

    @Test
    void places_author_and_topic_candidates_before_allocating_the_discovery_position() {
        LocalDateTime recent = LocalDateTime.now().minusHours(2);
        var followedCandidate = recommendedArticle(42, 1);
        var topicCandidate = recommendedArticle(31, 2);
        var underexposedCandidate = ArticleDO.builder().id(23).createTime(recent).build();
        when(articleMapper.selectHomeRecommendationCandidates(7, 150)).thenReturn(List.of(
                recommendedArticle(8, 1), followedCandidate, topicCandidate, underexposedCandidate));
        when(homeRecommendationFollowing.selectFollowedTopics(eq("7"), any()))
                .thenReturn(List.of(followedCandidate, topicCandidate));
        when(homeRecommendationFollowing.selectFollowedAuthors(eq("7"), any()))
                .thenReturn(List.of(followedCandidate));
        var topic = new MatchedTopicVO(7, "TOPIC_REDIS", "Redis");
        when(homeRecommendationFollowing.findMatchedTopics("7", List.of(31)))
                .thenReturn(Map.of(31, List.of(topic)));
        when(homeRecommendationMapper.countVisibleImpressions(eq(List.of(23)), any())).thenReturn(List.of());
        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            var page = service.getSystemRecommendPage(1, 15);
            assertThat(page.list()).extracting(ArticleListVO::getId).containsExactly(42, 23, 31, 8);
            assertThat(page.total()).isEqualTo(4);
            assertThat(page.sources()).hasSize(4).containsEntry(42, Source.FOLLOWED_AUTHOR)
                    .containsEntry(31, Source.FOLLOWED_TOPIC).containsEntry(23, Source.PUBLIC)
                    .containsEntry(8, Source.PUBLIC);
            assertThat(page.followedTopics()).hasSize(1).containsEntry(31, List.of(topic));
            var secondPage = service.getSystemRecommendPage(2, 2);
            assertThat(secondPage.total()).isEqualTo(page.total());
            assertThat(secondPage.list()).extracting(ArticleListVO::getId).containsExactly(8, 23);
            assertThat(secondPage.sources()).containsOnlyKeys(8, 23);
        } finally {
            UserContext.remove();
        }
    }

    @Test
    void fits_discovery_into_the_requested_page_without_changing_its_membership() {
        LocalDateTime recent = LocalDateTime.now().minusHours(2);
        when(articleMapper.selectHomeRecommendationCandidates(null, 150))
                .thenReturn(List.of(8, 7, 6, 5, 4, 3, 2, 1).stream()
                        .map(id -> ArticleDO.builder().id(id).category(1).status(ArticleStatus.PUBLISHED)
                                .createTime(recent).build())
                        .toList());
        when(homeRecommendationMapper.countVisibleImpressions(eq(List.of(3, 2, 1)), any()))
                .thenReturn(List.of(new ArticleImpressions(3, 12), new ArticleImpressions(2, 10)));

        var page = service.getSystemRecommendPage(2, 4);

        assertThat(page.total()).isEqualTo(8L);
        assertThat(page.list()).extracting(ArticleListVO::getId).containsExactly(4, 1, 3, 2);
    }

    @Test
    void getHotPageShouldKeepRedisRankOrderWithoutFillingLatestArticles() {
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenReturn(3L);
        when(zSetOperations.reverseRange(HOT_ALL_KEY, 0L, 14L)).thenReturn(linkedSet(13, 17, 25));
        when(articleMapper.selectBatchIds(anyList())).thenReturn(List.of(
            article(13, ArticleStatus.PUBLISHED),
            article(17, ArticleStatus.PUBLISHED),
            article(25, ArticleStatus.PUBLISHED)
        ));

        PageResult<ArticleListVO> result = service.getHotPage(1, 5);

        assertThat(result.getList()).extracting(ArticleListVO::getId)
            .containsExactly(13, 17, 25);
        assertThat(result.getTotal()).isEqualTo(3L);
        verify(zSetOperations).zCard(HOT_ALL_KEY);
        verify(service, never()).toBean(eq(1), eq(5), any(Wrapper.class));
    }

    @Test
    void getHotPageHidesSuspendedArticlesWithoutRemovingTheirScores() {
        var suspended = article(13, ArticleStatus.PUBLISHED);
        suspended.setModerationId(8);
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenReturn(2L);
        when(zSetOperations.reverseRange(HOT_ALL_KEY, 0L, 14L)).thenReturn(linkedSet(13, 17));
        when(articleMapper.selectBatchIds(anyList())).thenReturn(List.of(suspended, article(17, ArticleStatus.PUBLISHED)));

        assertThat(service.getHotPage(1, 5).getList()).extracting(ArticleListVO::getId).containsExactly(17);
        verify(zSetOperations, never()).remove(HOT_ALL_KEY, 13);
    }

    @Test
    void continuesFromTheFirstUnseenRankAfterRemovingAFullBatch() {
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenReturn(4L);
        when(zSetOperations.reverseRange(HOT_ALL_KEY, 0L, 2L))
                .thenReturn(linkedSet(11, 12, 13), linkedSet(14));
        when(articleMapper.selectBatchIds(anyList())).thenReturn(List.of(), List.of(article(14, ArticleStatus.PUBLISHED)));
        when(zSetOperations.remove(HOT_ALL_KEY, 11, 12, 13)).thenReturn(3L);

        var result = service.getHotPage(1, 1);

        assertThat(result.getList()).extracting(ArticleListVO::getId).containsExactly(14);
        assertThat(result.getTotal()).isEqualTo(1L);
        verify(zSetOperations).remove(HOT_ALL_KEY, 11, 12, 13);
    }

    @Test
    void doesNotSwitchToRecentArticlesBeyondTheEndOfTheRanking() {
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenReturn(1L);
        when(zSetOperations.reverseRange(HOT_ALL_KEY, 0L, 5L)).thenReturn(linkedSet(13));
        when(articleMapper.selectBatchIds(anyList())).thenReturn(List.of(article(13, ArticleStatus.PUBLISHED)));

        var page = service.getHotPage(2, 1);

        assertThat(page.getList()).isEmpty();
        assertThat(page.getTotal()).isOne();
        verify(service, never()).toBean(eq(2), eq(1), any(Wrapper.class));
    }

    @Test
    void skipsDuplicateEncodingsButKeepsTheOriginalMemberWhenCleanupFails() {
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenReturn(4L);
        when(zSetOperations.reverseRange(HOT_ALL_KEY, 0L, 11L)).thenReturn(linkedSet("17", 17, "bad", 25));
        when(articleMapper.selectBatchIds(List.of(17, 25))).thenReturn(List.of(
                article(25, ArticleStatus.PUBLISHED), article(17, ArticleStatus.PUBLISHED)));
        when(zSetOperations.remove(HOT_ALL_KEY, 17, "bad")).thenThrow(new RuntimeException("unavailable"));

        assertThat(service.getHotPage(1, 4).getList()).extracting(ArticleListVO::getId).containsExactly(17, 25);
    }

    @Test
    void getHotPageShouldDropInvalidRankMembersInsteadOfMergingFallbackArticles() {
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenReturn(3L);
        when(zSetOperations.remove(HOT_ALL_KEY, 13, 17)).thenReturn(2L);
        when(zSetOperations.reverseRange(HOT_ALL_KEY, 0L, 14L)).thenReturn(linkedSet(13, 17, 25));
        when(articleMapper.selectBatchIds(anyList())).thenReturn(List.of(
            article(13, ArticleStatus.DRAFT),
            article(17, ArticleStatus.DELETED),
            article(25, ArticleStatus.PUBLISHED)
        ));

        PageResult<ArticleListVO> result = service.getHotPage(1, 5);

        assertThat(result.getList()).extracting(ArticleListVO::getId)
            .containsExactly(25);
        assertThat(result.getTotal()).isEqualTo(1L);
        verify(zSetOperations).remove(HOT_ALL_KEY, 13, 17);
        verify(service, never()).toBean(eq(1), eq(5), any(Wrapper.class));
    }

    @Test
    void getHotPageShouldTriggerLazyInitializationWhenGlobalRankIsEmpty() {
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenReturn(0L, 2L);
        when(interactionClient.initializeAllHotRankIfAbsent()).thenReturn(CommonResult.success(2L));
        when(zSetOperations.reverseRange(HOT_ALL_KEY, 0L, 14L)).thenReturn(linkedSet(13, 17));
        when(articleMapper.selectBatchIds(anyList())).thenReturn(List.of(
            article(13, ArticleStatus.PUBLISHED),
            article(17, ArticleStatus.PUBLISHED)
        ));

        PageResult<ArticleListVO> result = service.getHotPage(1, 5);

        assertThat(result.getList()).extracting(ArticleListVO::getId)
            .containsExactly(13, 17);
        assertThat(result.getTotal()).isEqualTo(2L);
        verify(interactionClient).initializeAllHotRankIfAbsent();
    }

    @Test
    void getTodayHotPageShouldPrioritizeDayRankAndFillFromOverallRank() {
        when(zSetOperations.zCard(HOT_DAY_KEY)).thenReturn(2L);
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenReturn(5L);
        when(zSetOperations.reverseRange(HOT_DAY_KEY, 0L, 14L)).thenReturn(linkedSet(13, 17));
        when(zSetOperations.reverseRange(HOT_ALL_KEY, 0L, 14L)).thenReturn(linkedSet(17, 25, 24, 23));
        when(articleMapper.selectBatchIds(anyList())).thenReturn(
            List.of(
                article(13, ArticleStatus.PUBLISHED),
                article(17, ArticleStatus.PUBLISHED)
            ),
            List.of(
                article(17, ArticleStatus.PUBLISHED),
                article(25, ArticleStatus.PUBLISHED),
                article(24, ArticleStatus.PUBLISHED),
                article(23, ArticleStatus.PUBLISHED)
            )
        );

        PageResult<ArticleListVO> result = service.getTodayHotPage(1, 5);

        assertThat(result.getList()).extracting(ArticleListVO::getId)
            .containsExactly(13, 17, 25, 24, 23);
        assertThat(result.getTotal()).isEqualTo(5L);
        verify(service, never()).toBean(eq(1), eq(5), any(Wrapper.class));
    }

    @Test
    void getTodayHotPageShouldReturnDayRankWhenGlobalRankIsEmpty() {
        when(zSetOperations.zCard(HOT_DAY_KEY)).thenReturn(7L);
        when(zSetOperations.reverseRange(HOT_DAY_KEY, 0L, 14L)).thenReturn(linkedSet(13, 17, 25, 24, 23, 26, 22));
        when(articleMapper.selectBatchIds(anyList())).thenReturn(List.of(
            article(13, ArticleStatus.PUBLISHED),
            article(17, ArticleStatus.PUBLISHED),
            article(25, ArticleStatus.PUBLISHED),
            article(24, ArticleStatus.PUBLISHED),
            article(23, ArticleStatus.PUBLISHED),
            article(26, ArticleStatus.PUBLISHED),
            article(22, ArticleStatus.PUBLISHED)
        ));

        PageResult<ArticleListVO> result = service.getTodayHotPage(1, 5);

        assertThat(result.getList()).extracting(ArticleListVO::getId)
            .containsExactly(13, 17, 25, 24, 23);
        assertThat(result.getTotal()).isEqualTo(7L);
        verify(zSetOperations, never()).zCard(HOT_ALL_KEY);
        verify(service, never()).toBean(eq(1), eq(5), any(Wrapper.class));
    }

    @Test
    void getTodayHotPageShouldKeepDayRankWhenGlobalRankLookupFails() {
        when(zSetOperations.zCard(HOT_DAY_KEY)).thenReturn(2L);
        when(zSetOperations.reverseRange(HOT_DAY_KEY, 0L, 14L)).thenReturn(linkedSet(13, 17));
        when(articleMapper.selectBatchIds(anyList())).thenReturn(List.of(
            article(13, ArticleStatus.PUBLISHED),
            article(17, ArticleStatus.PUBLISHED)
        ));
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenThrow(new RuntimeException("global rank unavailable"));

        PageResult<ArticleListVO> result = service.getTodayHotPage(1, 5);

        assertThat(result.getList()).extracting(ArticleListVO::getId)
            .containsExactly(13, 17);
        assertThat(result.getTotal()).isEqualTo(2L);
        verify(service, never()).toBean(eq(1), eq(5), any(Wrapper.class));
    }

    @Test
    void getTodayHotPageShouldFallbackToTodayScopeInsteadOfGlobalHotPage() {
        when(zSetOperations.zCard(HOT_DAY_KEY)).thenReturn(0L);
        when(zSetOperations.zCard(HOT_ALL_KEY)).thenReturn(0L);
        when(interactionClient.initializeAllHotRankIfAbsent()).thenReturn(CommonResult.success(0L));
        PageResult<ArticleListVO> todayFallback = new PageResult<>(
            List.of(ArticleListVO.builder().id(25).build()),
            1L
        );
        doAnswer(invocation -> todayFallback)
            .when(service)
            .toBean(eq(1), eq(5), any(Wrapper.class));

        PageResult<ArticleListVO> result = service.getTodayHotPage(1, 5);

        assertThat(result.getList()).extracting(ArticleListVO::getId)
            .containsExactly(25);
        verify(service, never()).getHotPage(1, 5);
    }

    @Test
    void keepsListFieldsFromThePageQueryWithoutReloadingArticles() {
        LocalDateTime updateTime = LocalDateTime.of(2026, 7, 20, 10, 0);
        ArticleDO article = ArticleDO.builder().id(13).userId(3).contentType(1)
                .status(ArticleStatus.PUBLISHED).updateTime(updateTime).build();
        when(articleMapper.selectCustomizePage(any(), any())).thenReturn(new PageResult<>(List.of(article), 1L));

        PageResult<ArticleListVO> result = service.getNewPage(1, 10);

        assertThat(result.getList()).singleElement().satisfies(row -> {
            assertThat(row.getContentType()).isEqualTo(1);
            assertThat(row.getStatus()).isEqualTo(ArticleStatus.PUBLISHED.getStatus());
            assertThat(row.getUpdateTime()).isEqualTo(updateTime);
        });
        verify(articleMapper, never()).selectBatchIds(anyList());
    }

    @Test
    void keepsPageOrderAndSystemTagsWhenAuthorTagsFail() {
        var users = mock(UserClient.class);
        var tags = mock(AuthorTagService.class);
        var topics = mock(SystemTagService.class);
        var assembler = new ArticleListAssembler(users, interactionClient, tags, topics);
        var ids = List.of(42, 7);
        when(users.getUsersByIds(List.of(9))).thenReturn(CommonResult.success(List.of(
                UserResult.builder().id(9).photo("portrait").build())));
        when(interactionClient.getUserFootListByArticleIds(ids)).thenReturn(CommonResult.success(List.of(
                UserFootListVO.builder().articleId(7).viewCount(15L).build())));
        when(tags.getArticleAuthorTagMap(ids)).thenThrow(new IllegalStateException("unavailable"));
        when(topics.getArticleSystemTagMap(ids)).thenReturn(Map.of(7, List.of("MySQL")));
        var row = ArticleDO.builder().id(7).userId(9).title("标题").userName("作者").abstractText("摘要")
                .category(2).contentType(1).cover("cover").moderationId(17).status(ArticleStatus.PUBLISHED).build();

        var list = assembler.assemble(List.of(ArticleDO.builder().id(42).userId(9).build(), row, row));

        assertThat(list).extracting(ArticleListVO::getId).containsExactly(42, 7, 7);
        assertThat(list.get(0).getViewCount()).isZero();
        assertThat(list.get(1)).isEqualTo(ArticleListVO.builder().id(7).userId(9).title("标题").userName("作者")
                .abstractText("摘要").category(2).contentType(1).cover("cover").moderationId(17).status(2)
                .authorAvatar("portrait").viewCount(15L).systemTags(List.of("MySQL")).build());
        verify(users).getUsersByIds(List.of(9));
        verify(interactionClient).getUserFootListByArticleIds(ids);
    }

    private static ArticleDO article(Integer id, ArticleStatus status) {
        return ArticleDO.builder()
            .id(id)
            .status(status)
            .build();
    }

    private static ArticleDO recommendedArticle(int id, Integer category) {
        return ArticleDO.builder().id(id).category(category).status(ArticleStatus.PUBLISHED).build();
    }

    private static Set<Object> linkedSet(Object... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }
}
