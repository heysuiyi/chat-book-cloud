package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.ArticleModerationNotice;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ArticleModerationMapper;
import com.putl.articleservice.mapper.ArticleReviewLogMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.service.ArticleListCacheService;
import com.putl.articleservice.service.ArticleModerationService;
import com.putl.articleservice.service.ArticlePageService;
import com.putl.articleservice.service.ArticleTagService;
import com.putl.articleservice.service.AuthorTagService;
import com.putl.articleservice.service.DraftService;
import com.putl.articleservice.service.HomeRecommendationDiscovery;
import com.putl.articleservice.service.HomeRecommendationFollowing;
import com.putl.articleservice.service.SystemTagService;
import com.putl.articleservice.utils.PageResult;
import com.putl.interactionservice.api.InteractionClient;
import com.putl.userservice.api.UserClient;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "ARTICLE_MODERATION_MYSQL_URL", matches = ".+")
class ArticleModerationMysqlTest {
    @AfterEach
    void clearUser() {
        UserContext.remove();
    }

    @Test
    void moderationSurvivesWithdrawalAndProtectsPublicResultsAndCachedRankings() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getenv("ARTICLE_MODERATION_MYSQL_URL"),
                System.getenv("ARTICLE_MODERATION_MYSQL_USER"), System.getenv("ARTICLE_MODERATION_MYSQL_PASSWORD"));
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-article-moderation.sql"));
        migration.execute(dataSource);
        migration.execute(dataSource);

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setMapperLocations(new ClassPathResource("mapper/ArticleMapper.xml"));
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(ArticleModerationMapper.class);
        var template = new SqlSessionTemplate(sessions);
        var articles = template.getMapper(ArticleMapper.class);
        var records = template.getMapper(ArticleModerationMapper.class);
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var invalidation = mock(ArticleListCacheService.class);
        var moderation = new ArticleModerationService(articles, records, invalidation);
        var pages = new ArticlePagePageServiceImpl();
        var following = mock(HomeRecommendationFollowing.class, returnsFirstArg());
        ReflectionTestUtils.setField(pages, "homeRecommendationFollowing", following);
        ReflectionTestUtils.setField(pages, "homeRecommendationDiscovery",
                new HomeRecommendationDiscovery(mock(HomeRecommendationMapper.class)));
        ReflectionTestUtils.setField(pages, "articleMapper", articles);
        ReflectionTestUtils.setField(pages, BaseAbstractArticle.class, "interactionClient", mock(InteractionClient.class), InteractionClient.class);
        ReflectionTestUtils.setField(pages, BaseAbstractArticle.class, "userClient", mock(UserClient.class), UserClient.class);
        ReflectionTestUtils.setField(pages, BaseAbstractArticle.class, "authorTagService", mock(AuthorTagService.class), AuthorTagService.class);
        ReflectionTestUtils.setField(pages, BaseAbstractArticle.class, "systemTagService", mock(SystemTagService.class), SystemTagService.class);

        String title = UUID.randomUUID().toString();
        int authorId = ThreadLocalRandom.current().nextInt(1000, Integer.MAX_VALUE);
        var published = ArticleDO.builder().userId(authorId).title(title).status(ArticleStatus.PUBLISHED).build();
        var draft = ArticleDO.builder().userId(authorId).title(title + "-draft").status(ArticleStatus.DRAFT).build();
        articles.insert(published);
        articles.insert(draft);
        Integer id = published.getId();
        signIn(9);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> moderation.suspend(List.of(id), " ")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> moderation.suspend(List.of(id, draft.getId()), "规则")))
                .isInstanceOf(BusinessException.class);
        assertThat(articles.selectById(id).getModerationId()).isNull();
        signIn(authorId);
        assertThat(moderation.getAuthorNotices()).isEmpty();
        signIn(9);

        transactions.executeWithoutResult(status -> moderation.suspend(List.of(id), "  广告违规  "));
        Integer decisionId = articles.selectById(id).getModerationId();
        assertThat(decisionId).isNotNull();
        assertThat(moderation.getAuthorNotices()).isEmpty();
        verify(invalidation).evictHotCache();
        assertThat(articles.selectById(id).getStatus()).isEqualTo(ArticleStatus.PUBLISHED);
        assertThat(articles.selectPublicFilterPage(new Page<>(1, 10), null, null, null, title, null).getRecords())
                .isEmpty();
        assertThat(pages.getSystemRecommendPage(1, 10).getList()).extracting(ArticleListVO::getId).doesNotContain(id);
        assertThat(pages.getPersonalRecommendPage(1, 10).getList()).extracting(ArticleListVO::getId).doesNotContain(id);
        assertThat(pages.selectIds(List.of(id))).isEmpty();
        assertThat(pages.relatedPage(id, 1, 10).getList()).isEmpty();

        var cacheManager = new ConcurrentMapCacheManager("hotArticleListCache");
        var oldPage = new PageResult<>(List.of(ArticleListVO.builder().id(id).build()), 1L);
        cacheManager.getCache("hotArticleListCache").put("hot:1:10", oldPage);
        var hotPages = mock(ArticlePageService.class);
        when(hotPages.getHotPage(1, 10)).thenReturn(PageResult.empty());
        assertThat(new ArticleListCacheServiceImpl(hotPages, articles, cacheManager).getHotPage(1, 10).getList()).isEmpty();

        signIn(authorId);
        assertThat(moderation.getAuthorNotices()).extracting(ArticleModerationNotice::reason).containsExactly("广告违规");
        var authorActions = new ArticleServiceImpl(articles, mock(ArticleInfoMapper.class), mock(ArticleReviewLogMapper.class),
                mock(InteractionClient.class), mock(UserClient.class), mock(ArticleTagService.class),
                mock(AuthorTagService.class), mock(SystemTagService.class), mock(DraftService.class));
        transactions.executeWithoutResult(status -> authorActions.transitionOwnedArticle(id, false));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> authorActions.republishOwnedArticle(id)))
                .isInstanceOf(BusinessException.class);
        signIn(9);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> moderation.restore(id, decisionId + 1)))
                .isInstanceOf(BusinessException.class);
        transactions.executeWithoutResult(status -> moderation.restore(id, decisionId));
        assertThat(articles.selectById(id).getModerationId()).isNull();
        assertThat(articles.selectById(id).getStatus()).isEqualTo(ArticleStatus.UNPUBLISHED);
        assertThat(pages.selectIds(List.of(id))).isEmpty();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> moderation.restore(id, decisionId)))
                .isInstanceOf(BusinessException.class);
        signIn(authorId);
        assertThat(moderation.getAuthorNotices()).extracting(ArticleModerationNotice::actionType)
                .containsExactly("ARTICLE_RESTORED", "ARTICLE_SUSPENDED");

        var stillPublished = ArticleDO.builder().userId(authorId).title(title + "-public")
                .status(ArticleStatus.PUBLISHED).build();
        articles.insert(stillPublished);
        signIn(9);
        transactions.executeWithoutResult(status -> moderation.suspend(List.of(stillPublished.getId()), "复核前暂停展示"));
        Integer secondDecision = articles.selectById(stillPublished.getId()).getModerationId();
        transactions.executeWithoutResult(status -> moderation.restore(stillPublished.getId(), secondDecision));
        assertThat(pages.selectIds(List.of(stillPublished.getId()))).extracting(ArticleListVO::getId)
                .containsExactly(stillPublished.getId());
    }

    private static void signIn(int id) {
        UserContext.setUser(UserInfo.builder().userId(Integer.toString(id)).build());
    }
}
