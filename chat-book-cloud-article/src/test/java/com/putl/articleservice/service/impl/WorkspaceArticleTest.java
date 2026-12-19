package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.config.ArticleFeignConfig;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleItem;
import com.putl.articleservice.controller.vo.ArticleVO;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ArticleReviewLogMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.mapper.entity.ArticleInfoDO;
import com.putl.articleservice.service.ArticleTagService;
import com.putl.articleservice.service.AuthorTagService;
import com.putl.articleservice.service.DraftService;
import com.putl.articleservice.service.SystemTagService;
import com.putl.interactionservice.api.InteractionClient;
import com.putl.userservice.api.UserClient;
import feign.Feign;
import feign.Response;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import fun.amireux.chat.book.framework.mvc.security.filter.UserContextFilter;
import jakarta.servlet.ServletException;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.http.HttpMessageConverters;
import org.springframework.cloud.openfeign.support.SpringEncoder;
import org.springframework.cloud.openfeign.support.SpringMvcContract;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class WorkspaceArticleTest {
    private final ArticleMapper articles = mock(ArticleMapper.class);
    private final ArticleInfoMapper contents = mock(ArticleInfoMapper.class);
    private final DraftService drafts = mock(DraftService.class);
    private final ArticleServiceImpl service = new ArticleServiceImpl(articles, contents, mock(ArticleReviewLogMapper.class),
            mock(InteractionClient.class), mock(UserClient.class), mock(ArticleTagService.class),
            mock(AuthorTagService.class), mock(SystemTagService.class), drafts);

    @BeforeAll
    static void initMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ArticleDO.class);
    }

    @BeforeEach
    void setUser() {
        UserContext.setUser(UserInfo.builder().userId("7").build());
    }

    @AfterEach
    void clearUser() {
        UserContext.remove();
    }

    @Test
    void signsOnlyWorkspaceReadsAndPropagatesTheAuthenticatedOwnerThroughFeign() {
        UserContext.remove();
        var filter = new UserContextFilter(mock(JwtUtil.class));
        ReflectionTestUtils.setField(filter, "internalSecret", "test-secret");
        var identities = new ArrayList<String>();
        ArticleClient client = Feign.builder().contract(new SpringMvcContract())
                .encoder(new SpringEncoder(HttpMessageConverters::new))
                .requestInterceptor(new ArticleFeignConfig().workspaceIdentity("test-secret"))
                .client((request, options) -> {
                    if (request.url().contains(ArticleFeignConfig.WORKSPACE_PAGE)) {
                        assertThat(request.httpMethod().name()).isEqualTo("POST");
                        assertThat(request.url()).contains("userId=7", "pageNo=2", "pageSize=12", "keyword=")
                                .doesNotContain("matchingArticleIds");
                        assertThat(new String(request.body(), StandardCharsets.UTF_8)).isEqualTo("[42,43]");
                    }
                    var http = new MockHttpServletRequest();
                    request.headers().forEach((name, values) -> values.forEach(value -> http.addHeader(name, value)));
                    try {
                        filter.doFilter(http, new MockHttpServletResponse(), (req, resp) -> identities.add(UserContext.getUserId()));
                    } catch (ServletException failure) {
                        throw new AssertionError(failure);
                    }
                    return Response.builder().request(request).status(204).build();
                }).target(ArticleClient.class, "http://article");

        client.getWorkspaceArticle(7, 42);
        client.pageWorkspaceArticles(7, 2, 12, "创作", List.of(42, 43));
        client.queryArticle(42);
        assertThat(identities).containsExactly("7", "7", null);
    }

    @ParameterizedTest
    @EnumSource(value = ArticleStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "DELETED")
    void readsTheCurrentVersionFromTheOwnersLinkedDraftWithoutRequiringASession(ArticleStatus status) {
        var article = ArticleDO.builder().id(42).userId(7).workspaceDraftId(81).status(status).build();
        var draft = DraftDetailDTO.builder().articleId(42).userId(7).draftId(81).currentVersionNo(4)
                .status(status.name()).title("正在编辑").content("正文").build();
        when(articles.selectById(42)).thenReturn(article);
        when(drafts.getDraftDetail(81)).thenReturn(draft);

        assertThat(service.getWorkspaceArticle(7, 42)).isSameAs(draft);
        verify(drafts).getDraftDetail(81);
        verifyNoMoreInteractions(drafts);
        verifyNoInteractions(contents);
    }

    @Test
    void opensLegacyArticlesReadOnlyWithoutCreatingDraftHistory() {
        var article = ArticleDO.builder().id(42).userId(7).title("历史文章").abstractText("旧摘要")
                .status(ArticleStatus.UNPUBLISHED).build();
        when(articles.selectById(42)).thenReturn(article);
        when(contents.selectOne(any())).thenReturn(ArticleInfoDO.builder().articleId(42).userId(7).content("旧正文").build());

        var result = service.getWorkspaceArticle(7, 42);
        assertThat(result).isEqualTo(DraftDetailDTO.builder().articleId(42).userId(7).status("UNPUBLISHED")
                .title("历史文章").summary("旧摘要").content("旧正文").build());
        verify(articles).selectById(42);
        verify(contents).selectOne(any());
        verifyNoMoreInteractions(articles, contents);
        verifyNoInteractions(drafts);
    }

    @Test
    void doesNotExposeAnotherAuthorsPublicArticleOrDeletedOrModeratedArticles() {
        when(articles.selectById(42)).thenReturn(
                ArticleDO.builder().id(42).userId(8).status(ArticleStatus.PUBLISHED).build(),
                ArticleDO.builder().id(42).userId(7).status(ArticleStatus.DELETED).build(),
                ArticleDO.builder().id(42).userId(7).status(ArticleStatus.PUBLISHED).moderationId(3).build(),
                null);
        for (int i = 0; i < 4; i++) {
            assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> service.getWorkspaceArticle(7, 42))
                    .satisfies(error -> assertThat(error.getCode()).isEqualTo(404));
        }
        verifyNoInteractions(contents, drafts);
    }

    @Test
    void rejectsAConflictingUserContextBeforeReadingData() {
        UserContext.remove();
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> service.getWorkspaceArticle(7, 42));
        UserContext.setUser(UserInfo.builder().userId("8").build());
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> service.getWorkspaceArticle(7, 42));
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> service.pageWorkspaceArticles(7, 1, 12, null, List.of()));
        verifyNoInteractions(articles, drafts, contents);
    }

    @Test
    void rejectsBrokenLinksAndMissingVersionsWithoutReadingUnrelatedContent() {
        when(articles.selectById(42)).thenReturn(ArticleDO.builder().id(42).userId(7).workspaceDraftId(81)
                .status(ArticleStatus.DRAFT).build());
        when(drafts.getDraftDetail(81)).thenReturn(
                draft(8, 42, 81, 1), draft(7, 43, 81, 1), draft(7, 42, 82, 1), draft(7, 42, 81, null))
                .thenThrow(new IllegalArgumentException("草稿不存在"));
        for (int i = 0; i < 5; i++) {
            assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> service.getWorkspaceArticle(7, 42))
                    .satisfies(error -> assertThat(error.getCode()).isEqualTo(409));
        }
        verifyNoInteractions(contents);
    }

    private DraftDetailDTO draft(int userId, int articleId, int draftId, Integer version) {
        return DraftDetailDTO.builder().userId(userId).articleId(articleId).draftId(draftId)
                .status("DRAFT").currentVersionNo(version).build();
    }

    @Test
    void pagesAllOwnedWorkspacesByTitleAndRecentUpdateWithoutDependingOnDraftOrSession() {
        doAnswer(invocation -> {
            Page<ArticleDO> page = invocation.getArgument(0);
            LambdaQueryWrapper<ArticleDO> query = invocation.getArgument(1);
            assertThat(page.getCurrent()).isEqualTo(2);
            assertThat(page.getSize()).isEqualTo(12);
            assertThat(query.getSqlSegment()).contains("user_id =", "moderation_id IS NULL", "status IN", "title LIKE",
                    "ORDER BY update_time DESC,id DESC").doesNotContain("workspace_draft_id", "session");
            assertThat(query.getParamNameValuePairs().values()).containsExactlyInAnyOrder(
                    7, ArticleStatus.DRAFT, ArticleStatus.PENDING_REVIEW, ArticleStatus.PUBLISHED,
                    ArticleStatus.UNPUBLISHED, "%旧文%");
            page.setTotal(13);
            page.setRecords(List.of(ArticleDO.builder().id(42).title("旧文章").status(ArticleStatus.PENDING_REVIEW).build()));
            return page;
        }).when(articles).selectPage(org.mockito.ArgumentMatchers.<Page<ArticleDO>>any(), any());

        var result = service.pageWorkspaceArticles(7, 2, 12, " 旧文 ", List.of());
        assertThat(result.total()).isEqualTo(13);
        assertThat(result.list()).containsExactly(new WorkspaceArticleItem(42, "旧文章", "PENDING_REVIEW"));
        verifyNoInteractions(contents, drafts);
    }

    @Test
    void groupsMatchingSessionIdsAndTitlesInsideTheAuthorAndStatusFilters() {
        doAnswer(invocation -> {
            LambdaQueryWrapper<ArticleDO> query = invocation.getArgument(1);
            assertThat(query.getSqlSegment()).contains("user_id =", "moderation_id IS NULL", "status IN")
                    .containsPattern("AND \\(title LIKE [^)]* OR id IN \\([^)]+\\)\\)");
            assertThat(query.getParamNameValuePairs().values()).containsExactlyInAnyOrder(
                    7, ArticleStatus.DRAFT, ArticleStatus.PENDING_REVIEW, ArticleStatus.PUBLISHED,
                    ArticleStatus.UNPUBLISHED, "%对话%", 42, 43);
            return invocation.getArgument(0);
        }).when(articles).selectPage(org.mockito.ArgumentMatchers.<Page<ArticleDO>>any(), any());

        service.pageWorkspaceArticles(7, 1, 12, " 对话 ", List.of(42, 43));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void listsAllOwnedWorkspacesWithoutAKeyword(String keyword) {
        doAnswer(invocation -> {
            LambdaQueryWrapper<ArticleDO> query = invocation.getArgument(1);
            assertThat(query.getSqlSegment()).contains("user_id =", "moderation_id IS NULL", "status IN")
                    .doesNotContain("title LIKE", "id IN", " OR ");
            return invocation.getArgument(0);
        }).when(articles).selectPage(org.mockito.ArgumentMatchers.<Page<ArticleDO>>any(), any());

        service.pageWorkspaceArticles(7, 1, 12, keyword, null);
    }

    @ParameterizedTest
    @EnumSource(value = ArticleStatus.class, names = {"PENDING_REVIEW", "PUBLISHED"})
    void refusesToSaveReadOnlyLegacyArticlesBeforeCreatingVersionHistory(ArticleStatus status) {
        var article = ArticleDO.builder().id(42).userId(7).status(status).build();
        when(articles.selectById(42)).thenReturn(article);

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> service.saveDraft(ArticleVO.builder().id(42).title("尝试覆盖").build()))
                .satisfies(error -> assertThat(error.getCode()).isEqualTo(409));
        verifyNoInteractions(contents, drafts);
    }

    @Test
    void renamesOnlyTheTitleAndRecordsTheCurrentEditorVersion() {
        var article = ArticleDO.builder().id(42).userId(7).workspaceDraftId(81)
                .title("旧标题").status(ArticleStatus.DRAFT).build();
        when(articles.selectById(42)).thenReturn(article);
        when(articles.selectOne(any())).thenReturn(article);
        when(contents.selectOne(any())).thenReturn(ArticleInfoDO.builder().id(123).articleId(42).userId(7)
                .content("## 正文").contentFormat("MARKDOWN").build());
        when(drafts.currentVersion(81)).thenReturn(6);

        var result = service.renameArticle(42, "  新标题  ", "旧标题", 4);

        assertThat(result.getArticleId()).isEqualTo(42);
        assertThat(result.getCurrentVersionNo()).isEqualTo(6);
        assertThat(result.getStatus()).isEqualTo(ArticleStatus.DRAFT);
        var order = org.mockito.Mockito.inOrder(drafts, articles, contents);
        order.verify(drafts).renameEditorVersion(81, 7, 4, "新标题");
        order.verify(articles).selectOne(any());
        order.verify(contents).selectOne(any());
        order.verify(articles).updateById(org.mockito.ArgumentMatchers.<ArticleDO>argThat(update ->
                "新标题".equals(update.getTitle()) && update.getId() == 42 && update.getStatus() == null
                        && update.getCover() == null && update.getAbstractText() == null));
        order.verify(contents).updateById(org.mockito.ArgumentMatchers.<ArticleInfoDO>argThat(update ->
                "新标题".equals(update.getTitle()) && update.getId() == 123 && update.getContent() == null
                        && update.getContentFormat() == null));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" 　", "1234567890123456789012345678901234567890123456789"})
    void refusesInvalidWorkspaceTitlesBeforeWriting(String title) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> service.renameArticle(42, title, "旧标题", null))
                .satisfies(error -> assertThat(error.getCode()).isEqualTo(400));
        verifyNoInteractions(articles, drafts, contents);
    }

    @Test
    void rejectsRenamingOtherAuthorsOrReadOnlyArticlesAndConflictingTitles() {
        when(articles.selectById(42)).thenReturn(
                ArticleDO.builder().id(42).userId(8).status(ArticleStatus.DRAFT).build(),
                ArticleDO.builder().id(42).userId(7).status(ArticleStatus.DELETED).build(),
                ArticleDO.builder().id(42).userId(7).status(ArticleStatus.PUBLISHED).build(),
                ArticleDO.builder().id(42).userId(7).status(ArticleStatus.PENDING_REVIEW).build(),
                ArticleDO.builder().id(42).userId(7).status(ArticleStatus.UNPUBLISHED).moderationId(3).build(),
                ArticleDO.builder().id(42).userId(7).status(ArticleStatus.DRAFT).title("其他会话已改名").build());
        for (int code : List.of(403, 404, 409, 409, 409, 409)) {
            assertThatExceptionOfType(BusinessException.class)
                    .isThrownBy(() -> service.renameArticle(42, "新标题", "", null))
                    .satisfies(error -> assertThat(error.getCode()).isEqualTo(code));
        }
        verifyNoInteractions(drafts, contents);
    }

    @Test
    void rejectsConcurrentRenameAndStaleLegacyVersions() {
        when(articles.selectById(42)).thenReturn(ArticleDO.builder().id(42).userId(7).title("原题").status(ArticleStatus.DRAFT).build());
        when(articles.selectOne(any())).thenReturn(ArticleDO.builder().id(42).userId(7).title("他处改名").status(ArticleStatus.DRAFT).build());
        for (int version : List.of(1, 0)) {
            assertThatExceptionOfType(BusinessException.class)
                    .isThrownBy(() -> service.renameArticle(42, "新标题", "原题", version))
                    .satisfies(error -> assertThat(error.getCode()).isEqualTo(409));
        }
        verify(articles).selectOne(any());
        verifyNoInteractions(contents, drafts);
    }

    @Test
    void checksTheLockedStateAgainBeforeUpgradingLegacyHistory() {
        when(articles.selectById(42)).thenReturn(ArticleDO.builder().id(42).userId(7).status(ArticleStatus.DRAFT).build());
        when(articles.selectOne(any())).thenReturn(ArticleDO.builder().id(42).userId(7).status(ArticleStatus.PENDING_REVIEW).build());

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> service.saveDraft(ArticleVO.builder().id(42).title("尝试覆盖").build()))
                .satisfies(error -> assertThat(error.getCode()).isEqualTo(409));
        verifyNoInteractions(contents, drafts);
    }
}
