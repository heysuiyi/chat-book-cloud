package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.dto.AdminArticlePageRequestDTO;
import com.putl.articleservice.controller.vo.ArticleModerationNotice;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ArticleModerationMapper;
import com.putl.articleservice.mapper.ArticleModerationRevisionMapper;
import com.putl.articleservice.mapper.ArticleReviewLogMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.mapper.entity.ArticleInfoDO;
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
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-article-moderation.sql"),
                new ClassPathResource("db/migrate-article-moderation-review.sql"),
                new ClassPathResource("db/migrate-article-moderation-revision.sql"));
        migration.execute(dataSource);
        migration.execute(dataSource);

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setMapperLocations(new ClassPathResource("mapper/ArticleMapper.xml"));
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(ArticleModerationMapper.class);
        sessions.getConfiguration().addMapper(ArticleModerationRevisionMapper.class);
        sessions.getConfiguration().addMapper(ArticleInfoMapper.class);
        var template = new SqlSessionTemplate(sessions);
        var articles = template.getMapper(ArticleMapper.class);
        var records = template.getMapper(ArticleModerationMapper.class);
        var revisions = template.getMapper(ArticleModerationRevisionMapper.class);
        var contents = template.getMapper(ArticleInfoMapper.class);
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var invalidation = mock(ArticleListCacheService.class);
        var workspaceDrafts = mock(DraftService.class);
        var moderation = new ArticleModerationService(articles, contents, records, revisions, invalidation, workspaceDrafts);
        var pages = new ArticlePagePageServiceImpl();
        ReflectionTestUtils.setField(pages, "moderation", moderation);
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
        var draft = ArticleDO.builder().userId(authorId).title(title).status(ArticleStatus.DRAFT).build();
        articles.insert(published);
        articles.insert(draft);
        Integer id = published.getId();
        var exactMatch = AdminArticlePageRequestDTO.builder().pageNo(1).pageSize(10).articleId(id).build();
        assertThat(pages.getAdminFullPage(exactMatch).getList()).extracting(ArticleListVO::getId).containsExactly(id);
        exactMatch.setStatus(ArticleStatus.PENDING_REVIEW.getStatus());
        assertThat(pages.getAdminFullPage(exactMatch).getList()).isEmpty();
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

        Integer articleId = stillPublished.getId();
        transactions.executeWithoutResult(status -> moderation.suspend(List.of(articleId), "需要确认来源"));
        Integer reviewId = articles.selectById(articleId).getModerationId();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> moderation.requestReview(articleId, reviewId, "有来源")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("自己的文章");
        signIn(authorId);
        transactions.executeWithoutResult(status -> moderation.requestReview(articleId, reviewId, "来源在正文"));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> moderation.requestReview(articleId, reviewId, "重复")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已申请");
        signIn(9);
        var pending = AdminArticlePageRequestDTO.builder().pageNo(1).pageSize(10).reviewPending(true).build();
        assertThat(pages.getAdminFullPage(pending).getList()).anyMatch(article ->
                articleId.equals(article.getId()) && "来源在正文".equals(article.getModerationReview().request()));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> moderation.restore(articleId, reviewId)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("复审");
        transactions.executeWithoutResult(status -> moderation.decideReview(articleId, reviewId, true, "已确认来源"));
        assertThat(articles.selectById(articleId).isPubliclyVisible()).isTrue();
        assertThat(pages.getAdminFullPage(pending).getList()).noneMatch(article -> articleId.equals(article.getId()));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> moderation.decideReview(articleId, reviewId, false, "过期")))
                .isInstanceOf(BusinessException.class);
        signIn(authorId);
        assertThat(moderation.getAuthorNotices()).anyMatch(notice ->
                "ARTICLE_REVIEW_APPROVED".equals(notice.actionType()) && "已确认来源".equals(notice.reason()));

        signIn(9);
        transactions.executeWithoutResult(status -> moderation.suspend(List.of(articleId), "另一条处置"));
        Integer nextReviewId = articles.selectById(articleId).getModerationId();
        signIn(authorId);
        transactions.executeWithoutResult(status -> moderation.requestReview(articleId, nextReviewId, "请求复核"));
        signIn(9);
        transactions.executeWithoutResult(status -> moderation.decideReview(articleId, nextReviewId, false, "仍存在问题"));
        assertThat(articles.selectById(articleId).isPubliclyVisible()).isFalse();
        assertThat(records.selectById(nextReviewId).getReviewApproved()).isFalse();
        signIn(authorId);
        assertThat(moderation.getAuthorNotices()).anyMatch(notice ->
                "ARTICLE_REVIEW_REJECTED".equals(notice.actionType()) && "仍存在问题".equals(notice.reason()));

        contents.insert(ArticleInfoDO.builder().articleId(articleId).userId(authorId)
                .title(stillPublished.getTitle()).content("旧正文").contentFormat("MARKDOWN").build());
        assertThat(transactions.execute(status -> moderation.getRevisionBase(articleId, nextReviewId)).content())
                .isEqualTo("旧正文");
        var rejectedDraft = new ArticleModerationService.RevisionContent("第一稿", "摘要一", "第一稿正文", "MARKDOWN");
        transactions.executeWithoutResult(status -> moderation.submitRevision(articleId, nextReviewId, rejectedDraft, "补充来源"));
        var firstRevision = revisions.findLatestSummaries(List.of(nextReviewId)).get(0).getId();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                moderation.submitRevision(articleId, nextReviewId, rejectedDraft, "重复提交"))).isInstanceOf(BusinessException.class);
        assertThat(pages.selectIds(List.of(articleId))).isEmpty();
        assertThat(articles.selectById(articleId).getTitle()).isEqualTo(stillPublished.getTitle());
        signIn(9);
        var pendingRevisions = AdminArticlePageRequestDTO.builder().pageNo(1).pageSize(10).revisionPending(true).build();
        assertThat(pages.getAdminFullPage(pendingRevisions).getList()).anyMatch(row -> articleId.equals(row.getId())
                && firstRevision.equals(row.getModerationRevision().id()));
        var frozen = transactions.execute(status -> moderation.getRevisionForReview(articleId, nextReviewId, firstRevision));
        assertThat(frozen).isEqualTo(rejectedDraft);
        transactions.executeWithoutResult(status -> moderation.decideRevision(articleId, nextReviewId, firstRevision, false, "出处不完整"));
        assertThat(pages.selectIds(List.of(articleId))).isEmpty();

        signIn(authorId);
        var revisionBase = transactions.execute(status -> moderation.getRevisionBase(articleId, nextReviewId));
        assertThat(revisionBase).isEqualTo(rejectedDraft);
        var approvedDraft = new ArticleModerationService.RevisionContent("通过的标题", "通过的摘要", "通过的正文", "MARKDOWN");
        transactions.executeWithoutResult(status -> moderation.submitRevision(articleId, nextReviewId, approvedDraft, "补全出处"));
        var secondRevision = revisions.findLatestSummaries(List.of(nextReviewId)).get(0).getId();
        transactions.executeWithoutResult(status -> authorActions.transitionOwnedArticle(articleId, false));
        signIn(9);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                moderation.decideRevision(articleId, nextReviewId, firstRevision, true, "过期决议"))).isInstanceOf(BusinessException.class);
        transactions.executeWithoutResult(status -> moderation.decideRevision(articleId, nextReviewId, secondRevision, true, "来源确认"));
        assertThat(articles.selectById(articleId).getStatus()).isEqualTo(ArticleStatus.UNPUBLISHED);
        assertThat(articles.selectById(articleId).getTitle()).isEqualTo(approvedDraft.title());
        assertThat(contents.selectOne(Wrappers.<ArticleInfoDO>lambdaQuery()
                .eq(ArticleInfoDO::getArticleId, articleId)).getContent()).isEqualTo(approvedDraft.content());
        assertThat(pages.selectIds(List.of(articleId))).isEmpty();
        assertThat(pages.getAdminFullPage(pendingRevisions).getList()).noneMatch(row -> articleId.equals(row.getId()));
        signIn(authorId);
        assertThat(moderation.getAuthorNotices()).anyMatch(notice ->
                "ARTICLE_REVISION_APPROVED".equals(notice.actionType()) && "来源确认".equals(notice.reason()));

        int draftId = authorId;
        var publicAfterReview = ArticleDO.builder().userId(authorId).workspaceDraftId(draftId)
                .title(title + "-resume").status(ArticleStatus.PUBLISHED).build();
        articles.insert(publicAfterReview);
        var resumeId = publicAfterReview.getId();
        signIn(9);
        transactions.executeWithoutResult(status -> moderation.suspend(List.of(resumeId), "需补充出处"));
        var resumeModerationId = articles.selectById(resumeId).getModerationId();
        signIn(authorId);
        transactions.executeWithoutResult(status -> moderation.submitRevision(resumeId, resumeModerationId, approvedDraft, "补全出处"));
        var resumeRevisionId = revisions.findLatestSummaries(List.of(resumeModerationId)).get(0).getId();
        signIn(9);
        when(workspaceDrafts.currentVersion(draftId)).thenReturn(4);
        transactions.executeWithoutResult(status ->
                moderation.decideRevision(resumeId, resumeModerationId, resumeRevisionId, true, "来源确认"));
        verify(workspaceDrafts).saveEditorVersion(draftId, authorId, 4, approvedDraft.title(), approvedDraft.summary(), approvedDraft.content());
        var approvedPublicPage = pages.selectIds(List.of(resumeId));
        assertThat(approvedPublicPage).extracting(ArticleListVO::getTitle).containsExactly(approvedDraft.title());
        cacheManager.getCache("hotArticleListCache").put("hot:1:10", new PageResult<>(
                List.of(ArticleListVO.builder().id(resumeId).title(publicAfterReview.getTitle()).build()), 1L));
        when(hotPages.getHotPage(1, 10)).thenReturn(new PageResult<>(approvedPublicPage, 1L));
        assertThat(new ArticleListCacheServiceImpl(hotPages, articles, cacheManager).getHotPage(1, 10).getList())
                .extracting(ArticleListVO::getTitle).containsExactly(approvedDraft.title());
    }

    private static void signIn(int id) {
        UserContext.setUser(UserInfo.builder().userId(Integer.toString(id)).build());
    }
}
