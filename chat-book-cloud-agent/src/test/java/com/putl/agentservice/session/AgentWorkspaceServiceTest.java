package com.putl.agentservice.session;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.AgentWorkspaceMapper;
import com.putl.agentservice.mapper.AgentWorkspaceMapper.Workspace;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.WorkspaceArticleItem;
import com.putl.articleservice.api.dto.WorkspaceArticlePage;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentWorkspaceServiceTest {
    private final AgentWorkspaceMapper spaces = mock(AgentWorkspaceMapper.class);
    private final AgentSessionMapper sessions = mock(AgentSessionMapper.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final AgentWorkspaceService service = new AgentWorkspaceService(spaces, sessions, articles);
    private final Workspace space = new Workspace(8, "日报");

    @BeforeEach
    void setUp() {
        UserContext.setUser(UserInfo.builder().userId("7").build());
        when(spaces.find(7, 8)).thenReturn(space);
    }

    @AfterEach
    void clear() {
        UserContext.remove();
    }

    @Test
    void creatingListingRenamingAndDeletingDoNotCreateOrEditContent() {
        when(spaces.create(any())).thenAnswer(call -> {
            AgentWorkspaceMapper.NewWorkspace row = call.getArgument(0);
            assertEquals(7, row.getUserId());
            row.setId(8);
            return 1;
        });
        assertEquals(space, service.create(" 日报 "));
        assertThrows(IllegalArgumentException.class, () -> service.create("  "));
        assertThrows(IllegalArgumentException.class, () -> service.rename(8, "题".repeat(49)));
        when(spaces.page(any(), eq(7), eq("线索"))).thenReturn(
                new Page<Workspace>(1, 12, 1).setRecords(List.of(space)));
        assertEquals(List.of(space), service.page(1, 12, " 线索 ").list());
        when(spaces.rename(7, 8, "周报")).thenReturn(1);
        assertEquals(new Workspace(8, "周报"), service.rename(8, "周报"));
        when(spaces.delete(7, 8)).thenReturn(1);
        service.delete(8);
        verifyNoInteractions(articles, sessions);
    }

    @Test
    void rejectsForeignWorkspacesAndForeignSessions() {
        assertThrows(IllegalArgumentException.class, () -> service.move(11, 9));
        assertThrows(IllegalArgumentException.class, () -> service.rename(9, "周报"));
        assertThrows(IllegalArgumentException.class, () -> service.delete(9));
        assertThrows(IllegalArgumentException.class, () -> service.articles(9, false, 1, 12, ""));
        assertThrows(IllegalArgumentException.class, () -> service.setArticle(9, 42, true));
        assertThrows(IllegalArgumentException.class, () -> service.setArticle(9, 42, false));
        verifyNoInteractions(articles, sessions);
        assertThrows(IllegalArgumentException.class, () -> service.move(11, 8));
        verify(sessions).move(11, 7, 8);
    }

    @Test
    void rejectsUnrelatedArticlesIfTheArticleServiceDoesNotApplyTheFilter() {
        when(spaces.articles(8)).thenReturn(List.of(42));
        var unrelated = new WorkspaceArticleItem(88, "其他文章", "DRAFT");
        when(articles.pageWorkspaceArticles(7, 1, 12, null, List.of(42))).thenReturn(
                CommonResult.success(new WorkspaceArticlePage(List.of(unrelated), 1)));
        assertThrows(IllegalStateException.class, () -> service.articles(8, true, 1, 12, null));
    }

    @Test
    void movingInAndOutDoesNotDependOnTheArticleService() {
        when(sessions.move(11, 7, 8)).thenReturn(1);
        when(sessions.move(11, 7, null)).thenReturn(1);
        service.move(11, 8);
        service.move(11, null);
        verify(sessions).move(11, 7, 8);
        verify(sessions).move(11, 7, null);
        verifyNoInteractions(articles);
    }

    @Test
    void emptyFolderNeverFallsBackToAllArticlesAndLinksAreCheckedAgainstTheAuthor() {
        assertEquals(0, service.articles(8, true, 1, 12, "").total());
        verifyNoInteractions(articles);
        var article = new WorkspaceArticleItem(42, "首期", "DRAFT");
        var page = CommonResult.success(new WorkspaceArticlePage(List.of(article), 1));
        when(articles.pageWorkspaceArticles(7, 1, 1, null, List.of(42))).thenReturn(page);
        service.setArticle(8, 42, true);
        verify(spaces).link(8, 42);
        when(articles.pageWorkspaceArticles(7, 1, 1, null, List.of(99))).thenReturn(page);
        assertThrows(IllegalArgumentException.class, () -> service.setArticle(8, 99, true));
        verify(spaces, never()).link(8, 99);
        when(spaces.articles(8)).thenReturn(List.of(42, 43));
        when(articles.pageWorkspaceArticles(7, 1, 12, "首", List.of(42, 43))).thenReturn(page);
        var result = service.articles(8, true, 1, 12, " 首 ");
        assertEquals(List.of(article), result.list());
        assertEquals(List.of(42), result.linkedIds());
        service.setArticle(8, 42, false);
        verify(spaces).unlink(8, 42);
        verifyNoInteractions(sessions);
    }

    @Test
    void aLateReplyCannotOverwriteAnExplicitMoveOrRestoreADeletedWorkspace() {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(AgentSessionMapper.class);
        var mapper = AgentSessionMapper.class.getName() + ".";
        var snapshot = AgentSessionDO.builder().id(42).userId(7).workspaceId(8).title("日报").build();
        var insert = configuration.getMappedStatement(mapper + "insert").getBoundSql(snapshot).getSql();
        var update = configuration.getMappedStatement(mapper + "updateById").getBoundSql(Map.of("et", snapshot)).getSql();
        var move = configuration.getMappedStatement(mapper + "move").getBoundSql(
                Map.of("workspaceId", 10, "sessionId", 42, "userId", 7)).getSql();
        assertTrue(insert.contains("workspace_id"));
        assertTrue(update.contains("title") && !update.contains("workspace_id"));
        assertTrue(move.contains("SET workspace_id = ?") && move.contains("user_id = ?") && move.contains("status <> 'DELETED'"));
        assertFalse(move.contains("target_article_id") || move.contains("target_draft_id"));
    }

    @Test
    void workspaceSearchIsScopedToTheOwnersLiveThreadsWithoutLookingAtTheirManuscripts() {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(AgentWorkspaceMapper.class);
        var page = configuration.getMappedStatement(AgentWorkspaceMapper.class.getName() + ".page");
        assertEquals(Workspace.class, page.getResultMaps().get(0).getType());
        var sql = page.getBoundSql(Map.of("userId", 7, "keyword", "日报")).getSql();
        assertTrue(sql.contains("w.user_id = ?") && sql.contains("s.user_id = w.user_id"));
        assertTrue(sql.contains("s.workspace_id = w.id") && sql.contains("s.status != 'DELETED'"));
        assertFalse(sql.contains("article"));
        assertFalse(page.getBoundSql(Map.of("userId", 7)).getSql().contains("agent_session"));
    }
}
