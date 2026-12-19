package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftRepairRunResult;
import com.putl.articleservice.api.dto.DraftVersionAdoptRequest;
import com.putl.articleservice.api.dto.ResumeDraftRepairRequest;
import com.putl.articleservice.api.dto.FinishDraftRepairRequest;
import com.putl.articleservice.api.dto.StartDraftRepairRequest;
import com.putl.articleservice.api.dto.SaveDraftReviewRequest;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.controller.vo.ArticleVO;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleBookEditionMapper;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.ArticleDraftRepairRunMapper;
import com.putl.articleservice.mapper.ArticleDraftReviewMapper;
import com.putl.articleservice.mapper.ArticleDraftVersionMapper;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ArticleReviewLogMapper;
import com.putl.articleservice.model.book.BookManuscript;
import com.putl.articleservice.model.book.BookManuscript.Chapter;
import com.putl.articleservice.model.book.BookManuscript.ChapterReference;
import com.putl.articleservice.model.book.BookManuscript.FactObservation;
import com.putl.articleservice.model.book.BookManuscript.SourceRevision;
import com.putl.articleservice.model.book.BookManuscript.Term;
import com.putl.articleservice.model.book.BookManuscript.TermReference;
import com.putl.articleservice.model.book.BookManuscriptCheck.Code;
import com.putl.articleservice.model.book.BookManuscriptCheck.Issue;
import com.putl.articleservice.model.book.BookChapterEvidence.Origin;
import com.putl.articleservice.model.book.BookTerminologyFinding;
import com.putl.articleservice.service.BookManuscriptService;
import com.putl.articleservice.service.ArticleService;
import com.putl.articleservice.service.ArticleTagService;
import com.putl.articleservice.service.AuthorTagService;
import com.putl.articleservice.service.SystemTagService;
import com.putl.articleservice.service.BookEvidenceTrace;
import com.putl.articleservice.service.DraftService;
import com.putl.articleservice.service.DraftReviewArchive;
import com.putl.articleservice.service.RepairEvidenceFixture;
import com.putl.interactionservice.api.InteractionClient;
import com.putl.userservice.api.UserClient;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "WRITING_REPAIR_MYSQL_URL", matches = ".+")
class WritingPersistenceMysqlTest {

    @Test
    void backfillsOnlyUnambiguousLegacyWorkspacesAndKeepsTheirIdentityOnReplay() throws Exception {
        // Run the offline script against session-local copies, never other articles in the test database.
        String routine = "fixture_" + UUID.randomUUID().toString().replace("-", "");
        String script = new ClassPathResource("db/migrate-legacy-article-workspaces.sql")
                .getContentAsString(StandardCharsets.UTF_8)
                .replaceAll("(?m)^DELIMITER .*", "")
                .replace("cb_backfill_legacy_article_workspaces_v1", routine)
                .replaceAll("\\b(article|article_info|article_draft|article_draft_version)\\b", "fixture_$1");
        try (var connection = datasource().getConnection()) {
            var sql = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            for (String table : List.of("article", "article_info", "article_draft", "article_draft_version")) {
                sql.execute("CREATE TEMPORARY TABLE fixture_" + table + " LIKE " + table);
            }
            sql.execute("""
                    INSERT INTO fixture_article (id, user_id, title, status, workspace_draft_id, moderation_id, update_time)
                    VALUES (71, 7, '已发布', 2, NULL, NULL, '2024-04-03 02:01:00'),
                           (72, 7, '旧草稿', 0, NULL, NULL, NOW()), (73, 7, '旧关联', 0, 99, NULL, NOW()),
                           (74, 7, '已删除', -1, NULL, NULL, NOW()), (75, 7, '归属不一致', 0, NULL, NULL, NOW()),
                           (76, 7, '治理下架', 2, NULL, 3, NOW()), (77, 7, '缺少正文', 0, NULL, NULL, NOW())
                    """);
            sql.execute("""
                    INSERT INTO fixture_article_info (article_id, user_id, content_format, content)
                    VALUES (71, 7, 'HTML', '<p>原文</p>'), (72, 7, 'MARKDOWN', '## 第一节'),
                           (73, 7, 'HTML', '跳过'), (74, 7, 'HTML', '跳过'),
                           (75, 8, 'HTML', '跳过'), (76, 7, 'HTML', '跳过')
                    """);
            try {
                for (int pass = 0; pass < 2; pass++) {
                    for (String statement : script.split("\\$\\$")) {
                        if (!statement.isBlank()) sql.execute(statement);
                    }
                }
            } finally {
                sql.execute("DROP PROCEDURE IF EXISTS " + routine);
            }
            assertEquals(2, sql.queryForObject("SELECT COUNT(*) FROM fixture_article_draft", Integer.class));
            assertEquals(2, sql.queryForObject("SELECT COUNT(*) FROM fixture_article_draft_version", Integer.class));
            assertEquals(List.of("<p>原文</p>", "## 第一节"), sql.queryForList("""
                    SELECT v.content FROM fixture_article a
                    JOIN fixture_article_draft d ON a.workspace_draft_id = d.id AND a.user_id = d.user_id
                    JOIN fixture_article_draft_version v ON d.id = v.draft_id AND v.version_no = d.current_version_no
                    WHERE d.source_session_id IS NULL AND v.adopted = 1 AND v.source_type = 'USER_EDIT' AND v.version_no = 1
                    ORDER BY a.id
                    """, String.class));
            assertEquals(1, sql.queryForObject("""
                    SELECT COUNT(*) FROM fixture_article WHERE id = 71 AND status = 2 AND update_time = '2024-04-03 02:01:00'
                    """, Integer.class));
        }
    }

    @Test
    void renamingKeepsTheLegacyArticleAndBothEditorVersionsIntact() throws Exception {
        var datasource = datasource();
        var sql = new JdbcTemplate(datasource);
        try (var context = serviceContext(datasource)) {
            var articles = context.getBean(ArticleService.class);
            UserContext.setUser(UserInfo.builder().userId("701").build());
            new TransactionTemplate(context.getBean(DataSourceTransactionManager.class)).executeWithoutResult(tx -> {
                tx.setRollbackOnly();
                sql.update("""
                        INSERT INTO article (user_id, title, status, cover, category, article_type, abstract_text, creation_statement)
                        VALUES (701, '', 3, 'cover.jpg', 2, 'ORIGINAL', '原摘要', 'PERSONAL_VIEW')
                        """);
                int id = sql.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
                sql.update("""
                        INSERT INTO article_info (article_id, user_id, title, content_format, content)
                        VALUES (?, 701, '', 'MARKDOWN', '## 原正文')
                        """, id);
                var first = articles.renameArticle(id, "  第一次命名  ", "", 0);
                assertEquals(ArticleStatus.UNPUBLISHED, first.getStatus());
                assertEquals(2, first.getCurrentVersionNo());
                var second = articles.renameArticle(id, "新标题", "第一次命名", null);
                assertEquals(3, second.getCurrentVersionNo());
                assertNotNull(second.getUpdatedAt());
                assertEquals(1, sql.queryForObject("""
                        SELECT COUNT(*) FROM article a
                        JOIN article_info i ON a.id = i.article_id
                        JOIN article_draft d ON d.id = a.workspace_draft_id
                        WHERE a.id = ? AND a.title = '新标题' AND i.title = a.title AND d.title = a.title
                          AND d.current_version_no = 3 AND a.status = 3 AND a.cover = 'cover.jpg' AND a.category = 2
                          AND a.article_type = 'ORIGINAL' AND a.creation_statement = 'PERSONAL_VIEW'
                          AND a.abstract_text = '原摘要' AND d.summary = a.abstract_text
                          AND i.content_format = 'MARKDOWN' AND i.content = '## 原正文' AND d.content = i.content
                        """, Integer.class, id));
                assertEquals(List.of("", "第一次命名", "新标题"), sql.queryForList("""
                        SELECT v.title FROM article_draft_version v JOIN article a ON a.workspace_draft_id = v.draft_id
                        WHERE a.id = ? AND v.content = '## 原正文' AND v.summary = '原摘要'
                          AND v.source_type = 'USER_EDIT' ORDER BY v.version_no
                        """, String.class, id));
                assertEquals(409, assertThrows(BusinessException.class,
                        () -> articles.renameArticle(id, "旧画布", "新标题", 2)).getCode());
            });
        } finally {
            UserContext.remove();
        }
    }

    @Test
    void savesEditorDraftWithDefaultCreationTimeAndUsesFirstPublicationAfterApproval() throws Exception {
        var datasource = datasource();
        var sql = new JdbcTemplate(datasource);
        try (var context = serviceContext(datasource)) {
            var articles = context.getBean(ArticleService.class);
            var transaction = new TransactionTemplate(context.getBean(DataSourceTransactionManager.class));
            transaction.executeWithoutResult(status -> {
                status.setRollbackOnly();
                UserContext.setUser(UserInfo.builder().userId("701").username("作者").build());
                var command = ArticleVO.builder()
                        .title("创作时间回归")
                        .abstractText("保存并提交文章")
                        .content("正文。")
                        .contentFormat("MARKDOWN")
                        .category(0)
                        .contentType(0)
                        .articleType("ORIGINAL")
                        .authorTags(List.of("创作"))
                        .build();
                var draft = articles.saveDraft(command);
                assertEquals(ArticleStatus.DRAFT, draft.getStatus());
                int articleId = draft.getArticleId();
                var createdAt = sql.queryForObject(
                        "SELECT create_time FROM article WHERE id = ?", LocalDateTime.class, articleId);
                assertNotNull(createdAt);
                assertEquals(createdAt, sql.queryForObject(
                        "SELECT discovery_published_at FROM article WHERE id = ?", LocalDateTime.class, articleId));
                assertNull(firstPublishedAt(sql, articleId));

                // Separate both timestamps even if draft creation and approval occur in the same second.
                sql.update("UPDATE article SET create_time = ? WHERE id = ?", createdAt.minusDays(1), articleId);
                command.setId(articleId);
                command.setCurrentVersionNo(draft.getCurrentVersionNo());
                command.setUpdatedAt(draft.getUpdatedAt());
                assertEquals(ArticleStatus.PENDING_REVIEW, articles.publish(command).getStatus());
                assertNull(firstPublishedAt(sql, articleId));

                UserContext.setUser(UserInfo.builder().userId("702").build());
                articles.approveArticle(articleId);
                var publishedAt = firstPublishedAt(sql, articleId);
                assertNotNull(publishedAt);
                assertTrue(publishedAt.isAfter(createdAt.minusDays(1)));
                assertEquals(publishedAt, sql.queryForObject(
                        "SELECT discovery_published_at FROM article WHERE id = ?", LocalDateTime.class, articleId));
            });
        } finally {
            UserContext.remove();
        }
    }

    @Test
    void recordsFirstApprovalAtomicallyAndKeepsItAcrossRepublishing() throws Exception {
        var datasource = datasource();
        var sql = new JdbcTemplate(datasource);
        try (var context = serviceContext(datasource)) {
            var articles = context.getBean(ArticleService.class);
            int draftId = createChapter(context.getBean(DraftService.class), "旧草稿首次发表", "正文。");
            sql.update("""
                    INSERT INTO article (workspace_draft_id, user_id, article_type, create_time)
                    VALUES (?, 701, 'ORIGINAL', CURRENT_TIMESTAMP - INTERVAL 30 DAY)
                    """, draftId);
            int articleId = sql.queryForObject("SELECT id FROM article WHERE workspace_draft_id = ?", Integer.class, draftId);
            when(context.getBean(AuthorTagService.class).getArticleAuthorTags(articleId)).thenReturn(List.of("创作"));
            var publish = new WorkspaceArticleCommand(articleId, draftId, 701, 1, WorkspaceArticleCommand.Action.PUBLISH, null);
            assertEquals("PENDING_REVIEW", articles.changeWorkspaceArticle(publish));
            assertNull(firstPublishedAt(sql, articleId));

            UserContext.setUser(UserInfo.builder().userId("702").build());
            articles.rejectArticle(articleId, "补充案例");
            assertNull(firstPublishedAt(sql, articleId));
            assertEquals("PENDING_REVIEW", articles.changeWorkspaceArticle(publish));
            new TransactionTemplate(context.getBean(DataSourceTransactionManager.class)).executeWithoutResult(transaction -> {
                articles.approveArticle(articleId);
                transaction.setRollbackOnly();
            });
            assertNull(firstPublishedAt(sql, articleId));

            articles.approveArticle(articleId);
            var publishedAt = firstPublishedAt(sql, articleId);
            assertEquals(sql.queryForObject("""
                    SELECT create_time FROM article_review_log WHERE article_id = ? AND review_action = 'APPROVE'
                    """, LocalDateTime.class, articleId), publishedAt);
            assertTrue(publishedAt.isAfter(sql.queryForObject(
                    "SELECT create_time FROM article WHERE id = ?", LocalDateTime.class, articleId)));

            // Make a second approval detectably later even when both actions run within one second.
            var originalPublication = publishedAt.minusDays(1);
            sql.update("UPDATE article SET first_published_at = ? WHERE id = ?", originalPublication, articleId);
            UserContext.setUser(UserInfo.builder().userId("701").build());
            articles.transitionOwnedArticle(articleId, false);
            articles.republishOwnedArticle(articleId);
            assertEquals(originalPublication, firstPublishedAt(sql, articleId));
            UserContext.setUser(UserInfo.builder().userId("702").build());
            articles.approveArticle(articleId);
            assertEquals(originalPublication, firstPublishedAt(sql, articleId));
        } finally {
            UserContext.remove();
        }
    }

    @Test
    void backfillsLegacyPublicationUsingApprovalThenCreationAndLeavesDraftsUnknown() {
        var datasource = datasource();
        var sql = new JdbcTemplate(datasource);
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-article-first-publication.sql"));
        try {
            sql.update("""
                    INSERT INTO article (id, user_id, status, create_time) VALUES
                    (-101, 701, 0, '2025-01-01 00:00:00'),
                    (-102, 701, 3, '2025-02-01 00:00:00'),
                    (-103, 701, 0, '2025-03-01 00:00:00')
                    """);
            sql.update("""
                    INSERT INTO article_review_log (article_id, reviewer_id, review_action, create_time) VALUES
                    (-101, 702, 'REJECT', '2025-01-02 00:00:00'),
                    (-101, 702, 'APPROVE', '2025-01-04 00:00:00'),
                    (-101, 702, 'APPROVE', '2025-01-03 00:00:00')
                    """);
            migration.execute(datasource);
            migration.execute(datasource);
            assertEquals(LocalDateTime.parse("2025-01-03T00:00:00"), firstPublishedAt(sql, -101));
            assertEquals(LocalDateTime.parse("2025-02-01T00:00:00"), firstPublishedAt(sql, -102));
            assertNull(firstPublishedAt(sql, -103));
        } finally {
            sql.update("DELETE FROM article_review_log WHERE article_id = -101");
            sql.update("DELETE FROM article WHERE id IN (-101, -102, -103)");
        }
    }

    private LocalDateTime firstPublishedAt(JdbcTemplate sql, int articleId) {
        return sql.queryForObject("SELECT first_published_at FROM article WHERE id = ?", LocalDateTime.class, articleId);
    }

    @Test
    void publicationReceiptCommitsWithTheTransitionAndReplaysAfterStatusChanges() throws Exception {
        var datasource = datasource();
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-workspace-publication-approval.sql"));
        migration.execute(datasource);
        migration.execute(datasource);
        var sql = new JdbcTemplate(datasource);
        try (var context = serviceContext(datasource)) {
            var drafts = context.getBean(DraftService.class);
            var articles = context.getBean(ArticleService.class);
            int draftId = createChapter(drafts, "待送审", "该稿为原创内容。");
            sql.update("INSERT INTO article (workspace_draft_id, user_id, article_type) VALUES (?, 701, 'ORIGINAL')", draftId);
            int articleId = sql.queryForObject("SELECT id FROM article WHERE workspace_draft_id = ?", Integer.class, draftId);
            var tags = context.getBean(AuthorTagService.class);
            when(tags.getArticleAuthorTags(articleId)).thenReturn(List.of("创作"));
            String approvalId = UUID.randomUUID().toString();
            var command = new WorkspaceArticleCommand(articleId, draftId, 701, 1, WorkspaceArticleCommand.Action.PUBLISH, approvalId);
            new TransactionTemplate(context.getBean(DataSourceTransactionManager.class)).executeWithoutResult(transaction -> {
                assertEquals("PENDING_REVIEW", articles.changeWorkspaceArticle(command));
                transaction.setRollbackOnly();
            });
            assertEquals(0, sql.queryForObject("SELECT status FROM article WHERE id = ?", Integer.class, articleId));
            assertNull(articles.findPublicationReceipt(articleId, draftId, 701, 1, approvalId, WorkspaceArticleCommand.Action.PUBLISH));

            var workers = Executors.newFixedThreadPool(2);
            var ready = new CountDownLatch(2);
            try {
                Callable<String> submit = () -> {
                    ready.countDown();
                    assertTrue(ready.await(5, TimeUnit.SECONDS));
                    return articles.changeWorkspaceArticle(command);
                };
                var first = workers.submit(submit);
                var second = workers.submit(submit);
                assertEquals("PENDING_REVIEW", first.get(10, TimeUnit.SECONDS));
                assertEquals("PENDING_REVIEW", second.get(10, TimeUnit.SECONDS));
            } finally {
                workers.shutdownNow();
            }
            // One validation for the rolled-back transaction, and one for the committed submission.
            verify(tags, times(2)).getArticleAuthorTags(articleId);
            assertNull(articles.findPublicationReceipt(articleId, draftId, 702, 1, approvalId, WorkspaceArticleCommand.Action.PUBLISH));
            assertNull(articles.findPublicationReceipt(articleId, draftId, 701, 2, approvalId, WorkspaceArticleCommand.Action.PUBLISH));
            assertNull(articles.findPublicationReceipt(articleId, draftId, 701, 1, UUID.randomUUID().toString(), WorkspaceArticleCommand.Action.PUBLISH));
            assertNull(articles.findPublicationReceipt(articleId, draftId + 1, 701, 1, approvalId, WorkspaceArticleCommand.Action.PUBLISH));
            assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM article_publication_approval WHERE article_id = ?", Integer.class, articleId));
            sql.update("UPDATE article SET status = 2 WHERE id = ?", articleId);
            assertEquals("PENDING_REVIEW", articles.findPublicationReceipt(articleId, draftId, 701, 1, approvalId, WorkspaceArticleCommand.Action.PUBLISH));
            assertEquals("PENDING_REVIEW", articles.changeWorkspaceArticle(command));
            assertEquals(2, sql.queryForObject("SELECT status FROM article WHERE id = ?", Integer.class, articleId));
        }
    }

    @Test
    void unpublishReceiptCommitsAtomicallyAndCannotBeUsedToReplayPublication() throws Exception {
        var datasource = datasource();
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-workspace-publication-approval.sql"));
        migration.execute(datasource);
        var sql = new JdbcTemplate(datasource);
        try (var context = serviceContext(datasource)) {
            var drafts = context.getBean(DraftService.class);
            var articles = context.getBean(ArticleService.class);
            int draftId = createChapter(drafts, "已发布", "正文。");
            sql.update("INSERT INTO article (workspace_draft_id, user_id, article_type, status) VALUES (?, 701, 'ORIGINAL', 2)", draftId);
            int articleId = sql.queryForObject("SELECT id FROM article WHERE workspace_draft_id = ?", Integer.class, draftId);
            String approvalId = UUID.randomUUID().toString();
            var command = new WorkspaceArticleCommand(articleId, draftId, 701, 1, WorkspaceArticleCommand.Action.UNPUBLISH, approvalId);
            new TransactionTemplate(context.getBean(DataSourceTransactionManager.class)).executeWithoutResult(transaction -> {
                assertEquals("UNPUBLISHED", articles.changeWorkspaceArticle(command));
                transaction.setRollbackOnly();
            });
            assertEquals(2, sql.queryForObject("SELECT status FROM article WHERE id = ?", Integer.class, articleId));
            assertNull(articles.findPublicationReceipt(articleId, draftId, 701, 1, approvalId, command.action()));

            assertEquals("UNPUBLISHED", articles.changeWorkspaceArticle(command));
            assertEquals("UNPUBLISHED", articles.changeWorkspaceArticle(command));
            assertEquals(3, sql.queryForObject("SELECT status FROM article WHERE id = ?", Integer.class, articleId));
            var publish = WorkspaceArticleCommand.Action.PUBLISH;
            assertNull(articles.findPublicationReceipt(articleId, draftId, 701, 1, approvalId, publish));
            assertThrows(IllegalArgumentException.class, () -> articles.changeWorkspaceArticle(
                    new WorkspaceArticleCommand(articleId, draftId, 701, 1, publish, approvalId)));
            assertNull(articles.findPublicationReceipt(articleId, draftId, 702, 1, approvalId, command.action()));

            sql.update("UPDATE article SET status = 2 WHERE id = ?", articleId);
            assertEquals("UNPUBLISHED", articles.findPublicationReceipt(articleId, draftId, 701, 1, approvalId, command.action()));
            assertEquals("UNPUBLISHED", articles.changeWorkspaceArticle(command));
            assertEquals(2, sql.queryForObject("SELECT status FROM article WHERE id = ?", Integer.class, articleId));
            assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM article_publication_approval WHERE article_id = ?", Integer.class, articleId));
        }
    }

    @Test
    void deletionReceiptSurvivesLossOfDraftAccessAndIdentifiesTheExactApproval() throws Exception {
        var datasource = datasource();
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-workspace-publication-approval.sql"));
        migration.execute(datasource);
        var sql = new JdbcTemplate(datasource);
        try (var context = serviceContext(datasource)) {
            var drafts = context.getBean(DraftService.class);
            var articles = context.getBean(ArticleService.class);
            int draftId = createChapter(drafts, "准备删除", "正文。");
            sql.update("INSERT INTO article (workspace_draft_id, user_id, article_type) VALUES (?, 701, 'ORIGINAL')", draftId);
            int articleId = sql.queryForObject("SELECT id FROM article WHERE workspace_draft_id = ?", Integer.class, draftId);
            var projection = new WorkspaceArticleProjection(context.getBean(ArticleMapper.class), mock(ArticleInfoMapper.class));
            when(context.getBean(WorkspaceArticleProjection.class).find(draftId))
                    .thenAnswer(call -> projection.find(draftId));
            String approvalId = UUID.randomUUID().toString();
            var deletion = WorkspaceArticleCommand.Action.DELETE_DRAFT;
            var command = new WorkspaceArticleCommand(articleId, draftId, 701, 1, deletion, approvalId);
            assertThrows(IllegalArgumentException.class, () -> articles.changeWorkspaceArticle(
                    new WorkspaceArticleCommand(articleId, draftId, 701, 2, deletion, approvalId)));
            new TransactionTemplate(context.getBean(DataSourceTransactionManager.class)).executeWithoutResult(transaction -> {
                assertEquals("DELETED", articles.changeWorkspaceArticle(command));
                transaction.setRollbackOnly();
            });
            assertEquals(0, sql.queryForObject("SELECT status FROM article WHERE id = ?", Integer.class, articleId));
            assertNull(articles.findPublicationReceipt(articleId, draftId, 701, 1, approvalId, deletion));

            assertEquals("DELETED", articles.changeWorkspaceArticle(command));
            assertThrows(IllegalArgumentException.class, () -> drafts.getDraftDetail(draftId));
            assertEquals("DELETED", articles.findPublicationReceipt(articleId, draftId, 701, 1, approvalId, deletion));
            assertEquals("DELETED", articles.changeWorkspaceArticle(command));
            assertNull(articles.findPublicationReceipt(articleId, draftId, 702, 1, approvalId, deletion));
            assertNull(articles.findPublicationReceipt(articleId, draftId, 701, 1, UUID.randomUUID().toString(), deletion));
            assertNull(articles.findPublicationReceipt(articleId, draftId, 701, 1, approvalId, WorkspaceArticleCommand.Action.UNPUBLISH));
            assertThrows(IllegalArgumentException.class, () -> articles.changeWorkspaceArticle(
                    new WorkspaceArticleCommand(articleId, draftId, 701, 1, WorkspaceArticleCommand.Action.UNPUBLISH, approvalId)));
            assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM article_publication_approval WHERE article_id = ?", Integer.class, articleId));
        }
    }

    @Test
    void rollsBackAnIncompleteCommitAndReusesAConcurrentSuccessfulCommit() throws Exception {
        var datasource = datasource();
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-draft-repair-run.sql"));
        migration.execute(datasource);
        migration.execute(datasource);
        var sql = new JdbcTemplate(datasource);
        var key = new GeneratedKeyHolder();
        sql.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO article_draft (user_id, title, content, current_version_no)
                    VALUES (7, '稿件', '原文字句', 2)
                    """, Statement.RETURN_GENERATED_KEYS);
            return statement;
        }, key);
        int draftId = key.getKey().intValue();
        String operation = UUID.randomUUID().toString();
        var start = new StartDraftRepairRequest(draftId, 2, operation, "{\"replacement\":\"新内容\"}");
        var candidate = new CreateDraftVersionRequest();
        candidate.setDraftId(draftId);
        candidate.setBaseVersionNo(2);
        candidate.setSourceType("OPTIMIZE");
        candidate.setTitle("稿件");
        candidate.setContent("新内容");
        var finish = new FinishDraftRepairRequest(draftId, operation, "{\"status\":\"VERIFIED\"}", candidate);

        try (var context = serviceContext(datasource)) {
            var service = context.getBean(DraftService.class);
            service.startDraftRepair(start);
            sql.execute("""
                    CREATE TRIGGER test_fail_repair_result BEFORE UPDATE ON article_draft_repair_run
                    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '模拟检查点保存失败'
                    """);
            try {
                assertThrows(DataAccessException.class, () -> service.finishDraftRepair(finish));
                assertEquals(0, candidateCount(sql, draftId));
            } finally {
                sql.execute("DROP TRIGGER test_fail_repair_result");
            }
        }

        try (var restarted = serviceContext(datasource)) {
            var service = restarted.getBean(DraftService.class);
            assertEquals(new DraftRepairRunResult(null, null), service.startDraftRepair(start));
            var resume = new ResumeDraftRepairRequest(draftId, 7, 2, operation);
            assertNull(service.resumeDraftRepairAdoption(resume));
            var gate = new CountDownLatch(1);
            var workers = Executors.newFixedThreadPool(2);
            try {
                var first = workers.submit(() -> {
                    gate.await();
                    return service.finishDraftRepair(finish);
                });
                var second = workers.submit(() -> {
                    gate.await();
                    return service.finishDraftRepair(finish);
                });
                gate.countDown();
                assertEquals(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
            } finally {
                workers.shutdownNow();
            }
            assertEquals(1, candidateCount(sql, draftId));
            assertNull(service.findCompletedDraftRepair(draftId, 7, 2, operation));
            assertNull(service.resumeDraftRepairAdoption(new ResumeDraftRepairRequest(draftId, 8, 2, operation)));
            assertNull(service.resumeDraftRepairAdoption(new ResumeDraftRepairRequest(draftId, 7, 3, operation)));
            assertNull(service.resumeDraftRepairAdoption(new ResumeDraftRepairRequest(draftId, 7, 2, UUID.randomUUID().toString())));
            assertEquals(2, service.getDraftDetail(draftId).getCurrentVersionNo());
            var completed = new DraftRepairRunResult(finish.resultJson(), 3);
            var resumeReaders = Executors.newFixedThreadPool(2);
            var resumeGate = new CountDownLatch(1);
            try {
                var first = resumeReaders.submit(() -> {
                    resumeGate.await();
                    return service.resumeDraftRepairAdoption(resume);
                });
                var second = resumeReaders.submit(() -> {
                    resumeGate.await();
                    return service.resumeDraftRepairAdoption(resume);
                });
                resumeGate.countDown();
                assertEquals(completed, first.get(20, TimeUnit.SECONDS));
                assertEquals(completed, second.get(20, TimeUnit.SECONDS));
            } finally {
                resumeReaders.shutdownNow();
            }
            var adopted = new DraftVersionAdoptRequest();
            adopted.setDraftId(draftId);
            adopted.setBaseVersionNo(2);
            adopted.setVersionNo(3);
            service.adoptVersion(adopted);
            org.mockito.Mockito.verify(restarted.getBean(WorkspaceArticleProjection.class))
                    .updateDraft(draftId, "稿件", null, "新内容");
            assertEquals(1, candidateCount(sql, draftId));
            assertEquals(completed, service.startDraftRepair(start));
            assertEquals(completed, service.findCompletedDraftRepair(draftId, 7, 2, operation));
            assertNull(service.findCompletedDraftRepair(draftId, 8, 2, operation));
            assertNull(service.findCompletedDraftRepair(draftId, 7, 3, operation));
            assertNull(service.findCompletedDraftRepair(draftId, 7, 2, UUID.randomUUID().toString()));

            String unresolvedId = UUID.randomUUID().toString();
            service.startDraftRepair(new StartDraftRepairRequest(draftId, 3, unresolvedId, "{}"));
            var unresolved = service.finishDraftRepair(new FinishDraftRepairRequest(draftId, unresolvedId,
                    "{\"status\":\"UNRESOLVED\"}", null));
            service.saveEditorVersion(draftId, 7, 3, "作者另存", "", "作者编辑");
            assertNull(service.findCompletedDraftRepair(draftId, 7, 2, operation));
            assertNull(service.resumeDraftRepairAdoption(resume));
            assertEquals(unresolved, service.findCompletedDraftRepair(draftId, 7, 3, unresolvedId));
            assertEquals(unresolved, service.resumeDraftRepairAdoption(new ResumeDraftRepairRequest(draftId, 7, 3, unresolvedId)));
            assertEquals(4, service.getDraftDetail(draftId).getCurrentVersionNo());
        }
    }

    @Test
    void confirmedProjectCandidateIsSavedOnceAndCannotOverwriteAnotherBaseVersion() throws Exception {
        var datasource = datasource();
        var sql = new JdbcTemplate(datasource);
        try (var context = serviceContext(datasource)) {
            var drafts = context.getBean(DraftService.class);
            int draftId = createChapter(drafts, "原稿", "原文");
            var request = new CreateDraftVersionRequest();
            request.setDraftId(draftId);
            request.setBaseVersionNo(1);
            request.setUserId(701);
            request.setConfirmationId(UUID.randomUUID().toString());
            request.setSourceType("PROJECT");
            request.setTitle("候选");
            request.setContent("候选正文");

            var pool = Executors.newFixedThreadPool(2);
            int version;
            try {
                var first = pool.submit(() -> drafts.createDraftVersion(request));
                var second = pool.submit(() -> drafts.createDraftVersion(request));
                version = first.get(5, TimeUnit.SECONDS).getVersionNo();
                assertEquals(version, second.get(5, TimeUnit.SECONDS).getVersionNo());
            } finally {
                pool.shutdownNow();
            }
            assertEquals(2, candidateCount(sql, draftId));
            assertEquals(1, drafts.getDraftDetail(draftId).getCurrentVersionNo());
            var confirmationId = request.getConfirmationId();
            assertFalse(drafts.matchesCurrentConfirmation(draftId, 701, 1, version, confirmationId));
            adopt(drafts, draftId, 1, version);
            assertTrue(drafts.matchesCurrentConfirmation(draftId, 701, 1, version, confirmationId));
            assertFalse(drafts.matchesCurrentConfirmation(draftId, 701, 1, version, UUID.randomUUID().toString()));
            assertFalse(drafts.matchesCurrentConfirmation(draftId, 702, 1, version, confirmationId));
            assertFalse(drafts.matchesCurrentConfirmation(draftId, 701, version, version, confirmationId));
            assertEquals(version, drafts.createDraftVersion(request).getVersionNo());
            request.setUserId(702);
            assertThrows(IllegalArgumentException.class, () -> drafts.createDraftVersion(request));
            request.setUserId(701);
            request.setContent("其他正文");
            assertThrows(IllegalArgumentException.class, () -> drafts.createDraftVersion(request));
            request.setConfirmationId(UUID.randomUUID().toString());
            assertThrows(IllegalArgumentException.class, () -> drafts.createDraftVersion(request));
            assertEquals(2, candidateCount(sql, draftId));
            var newer = drafts.saveEditorVersion(draftId, 701, version, "作者另存", "", "作者编辑");
            assertFalse(drafts.matchesCurrentConfirmation(draftId, 701, 1, version, confirmationId));
            assertFalse(drafts.matchesCurrentConfirmation(draftId, 701, 1, newer, confirmationId));
            assertEquals(newer, drafts.getDraftDetail(draftId).getCurrentVersionNo());
        }
    }

    @Test
    void freezesThreeChaptersAndReplaysTheEditionAfterAnAdoption() throws Exception {
        var datasource = datasource();
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-book-edition.sql"));
        migration.execute(datasource);
        migration.execute(datasource);
        String editionId;
        byte[] firstDownload;
        List<BookTerminologyFinding> firstFindings;
        try (var context = serviceContext(datasource)) {
            var drafts = context.getBean(DraftService.class);
            var books = context.getBean(BookManuscriptService.class);
            String overviewBody = "📨 队列把生产者与消费者解耦。\n".repeat(35_000) + "示例按eventId去重。\n";
            int intro = createChapter(drafts, "概览", overviewBody);
            int consumer = createChapter(drafts, "幂等", "按 orderId 去重。\n");
            int retry = createChapter(drafts, "重试", "失败后沿用原 orderId。📨\n");
            var glossary = List.of(new Term("dedupe", "幂等键", "按 eventId 去重。", List.of("eventId"), List.of("orderId")));
            var overview = new Chapter("intro", "概览", intro, 1, null, null);
            String termRevision = books.check(701, new BookManuscript("queue", "消息队列实践", glossary, List.of(overview)))
                    .termRevisions().get("dedupe");
            var termRefs = List.of(new TermReference("dedupe", termRevision));
            var retryChapter = new Chapter("retry", "重试", retry, 1, termRefs,
                    List.of(new ChapterReference("consumer", consumer, 1)));
            var original = new BookManuscript("queue", "消息队列实践", glossary, List.of(overview,
                    new Chapter("consumer", "幂等", consumer, 1, termRefs, null), retryChapter));

            var published = books.freeze(701, original);
            editionId = published.editionId();
            firstDownload = books.download(701, editionId);
            assertTrue(firstDownload.length > 1_048_576);
            firstFindings = published.terminologyFindings();
            assertEquals(List.of(BookTerminologyFinding.Code.UNDECLARED_TERM, BookTerminologyFinding.Code.DEPRECATED_TERM_FORM,
                    BookTerminologyFinding.Code.DEPRECATED_TERM_FORM), firstFindings.stream().map(BookTerminologyFinding::code).toList());
            assertEquals(overviewBody.indexOf("eventId"), firstFindings.get(0).startOffset());
            assertEquals(original, books.getEdition(701, editionId).manuscript());
            assertThrows(IllegalArgumentException.class, () -> books.download(702, editionId));
            assertEquals(List.of(Code.DRAFT_UNAVAILABLE, Code.DRAFT_UNAVAILABLE, Code.DRAFT_UNAVAILABLE),
                    books.check(702, original).issues().stream().map(issue -> issue.code()).toList());

            var candidate = new CreateDraftVersionRequest();
            candidate.setDraftId(consumer);
            candidate.setBaseVersionNo(1);
            candidate.setSourceType("OPTIMIZE");
            candidate.setTitle("幂等");
            candidate.setContent("按 eventId 去重。\n");
            int version = drafts.createDraftVersion(candidate).getVersionNo();
            var amended = new BookManuscript("queue", "消息队列实践", glossary, List.of(overview,
                    new Chapter("consumer", "幂等", consumer, version, termRefs, null), retryChapter));
            assertTrue(books.check(701, original).ready());
            assertEquals(Code.DRAFT_VERSION_CHANGED, books.check(701, amended).issues().get(0).code());
            var adoption = new DraftVersionAdoptRequest();
            adoption.setDraftId(consumer);
            adoption.setBaseVersionNo(1);
            adoption.setVersionNo(version);
            drafts.adoptVersion(adoption);
            assertEquals(List.of(Code.DRAFT_VERSION_CHANGED, Code.CHAPTER_CHANGED),
                    books.check(701, original).issues().stream().map(issue -> issue.code()).toList());
            assertEquals(List.of(Code.CHAPTER_CHANGED),
                    books.check(701, amended).issues().stream().map(issue -> issue.code()).toList());
        }
        try (var restarted = serviceContext(datasource)) {
            var books = restarted.getBean(BookManuscriptService.class);
            assertArrayEquals(firstDownload, books.download(701, editionId));
            assertEquals(firstFindings, books.getEdition(701, editionId).terminologyFindings());
        }
    }

    @Test
    void freezesTheAdoptedRepairEvidenceAndReplaysItAfterTheDeclaredSourceChanges() throws Exception {
        var datasource = datasource();
        new ResourceDatabasePopulator(new ClassPathResource("db/migrate-draft-repair-run.sql"),
                new ClassPathResource("db/migrate-book-edition.sql")).execute(datasource);
        String editionId;
        byte[] markdown;
        try (var context = serviceContext(datasource)) {
            var drafts = context.getBean(DraftService.class);
            var books = context.getBean(BookManuscriptService.class);
            int intro = createChapter(drafts, "概览", "消息从生产者送到消费者。\n");
            int consumer = createChapter(drafts, "消费", "所有负载下延迟都会减半。\n");
            String claim = "固定负载下 P95 延迟从 100 毫秒降至 50 毫秒。";
            String content = "📨\n\n" + claim;
            String operation = UUID.randomUUID().toString();
            var fixture = new RepairEvidenceFixture(operation, consumer, 1, content, claim,
                    "v1", "实验记录：" + claim, claim);
            drafts.startDraftRepair(new StartDraftRepairRequest(consumer, 1, operation, fixture.inputJson()));
            var candidate = new CreateDraftVersionRequest();
            candidate.setDraftId(consumer);
            candidate.setBaseVersionNo(1);
            candidate.setSourceType("OPTIMIZE");
            candidate.setTitle("消费");
            candidate.setContent(content);
            int version = drafts.finishDraftRepair(new FinishDraftRepairRequest(consumer, operation,
                    fixture.resultJson(), candidate)).candidateVersionNo();
            var first = new Chapter("intro", "概览", intro, 1, null, null);
            var oldManuscript = new BookManuscript("queue-evidence", "队列证据", List.of(), List.of(first,
                    new Chapter("consumer", "消费", consumer, 1, null, null)));
            assertTrue(books.check(701, oldManuscript).chapterEvidence().isEmpty());
            var adoption = new DraftVersionAdoptRequest();
            adoption.setDraftId(consumer);
            adoption.setBaseVersionNo(1);
            adoption.setVersionNo(version);
            drafts.adoptVersion(adoption);
            var chapters = List.of(first, new Chapter("consumer", "消费", consumer, version, null, null));
            var manuscript = new BookManuscript("queue-evidence", "队列证据", List.of(), chapters,
                    List.of(new SourceRevision(RepairEvidenceFixture.SOURCE, "v1")));
            var edition = books.freeze(701, manuscript);
            editionId = edition.editionId();
            markdown = books.download(701, editionId);
            var provenance = edition.chapterEvidence().get(0);
            assertEquals(operation, provenance.operationId());
            assertEquals(version, provenance.versionNo());
            assertEquals(claim, provenance.claims().get(0).evidence().get(0).quote());
            var updated = new BookManuscript("queue-evidence", "队列证据", List.of(), chapters,
                    List.of(new SourceRevision(RepairEvidenceFixture.SOURCE, "v2")));
            var check = books.check(701, updated);
            assertFalse(check.ready());
            assertEquals(List.of(Code.SOURCE_CHANGED), check.issues().stream().map(issue -> issue.code()).toList());
            assertEquals("consumer", check.issues().get(0).chapterId());
            assertThrows(IllegalArgumentException.class, () -> books.freeze(701, updated));
            assertTrue(books.check(702, manuscript).chapterEvidence().isEmpty());
        }
        try (var restarted = serviceContext(datasource)) {
            var books = restarted.getBean(BookManuscriptService.class);
            assertEquals("v1", books.getEdition(701, editionId).chapterEvidence().get(0)
                    .claims().get(0).evidence().get(0).version());
            assertArrayEquals(markdown, books.download(701, editionId));
        }
    }

    private DriverManagerDataSource datasource() {
        return new DriverManagerDataSource(System.getenv("WRITING_REPAIR_MYSQL_URL"),
                System.getenv("WRITING_REPAIR_MYSQL_USER"), System.getenv("WRITING_REPAIR_MYSQL_PASSWORD"));
    }

    @Test
    void refreshesEvidenceOnTheSameVersionAndPreservesTheOldEdition() throws Exception {
        var datasource = datasource();
        new ResourceDatabasePopulator(new ClassPathResource("db/migrate-draft-review.sql"),
                new ClassPathResource("db/migrate-book-edition.sql")).execute(datasource);
        String firstEdition;
        try (var context = serviceContext(datasource)) {
            var drafts = context.getBean(DraftService.class);
            var archive = context.getBean(DraftReviewArchive.class);
            var books = context.getBean(BookManuscriptService.class);
            String claim = "实验只覆盖固定负载。";
            int draftId = createChapter(drafts, "消费", claim);
            var first = new RepairEvidenceFixture("audit", draftId, 1, claim, claim, "v1", "试验录：" + claim, claim);
            var old = new SaveDraftReviewRequest(draftId, 1, 701, first.inputJson(), first.reportJson());
            assertThrows(IllegalArgumentException.class, () ->
                    archive.save(new SaveDraftReviewRequest(draftId, 1, 702, first.inputJson(), first.reportJson())));
            String original = archive.save(old);
            assertEquals(original, archive.save(old));
            String approval = UUID.randomUUID().toString();
            assertNull(archive.findApproved(draftId, 701, 1, approval));
            var approved = new SaveDraftReviewRequest(draftId, 1, 701, first.inputJson(), first.reportJson(), approval);
            assertEquals(original, archive.save(approved));
            assertEquals(original, archive.save(approved));
            var recovered = archive.findApproved(draftId, 701, 1, approval);
            assertEquals(original, recovered.reviewId());
            assertEquals(first.reportJson(), recovered.reportJson());
            assertNull(archive.findApproved(draftId, 702, 1, approval));
            assertNull(archive.findApproved(draftId, 701, 2, approval));
            var chapters = List.of(new Chapter("consumer", "消费", draftId, 1, null, null));
            var plan = new BookManuscript("queue-audit", "固定负载", List.of(), chapters,
                    List.of(new SourceRevision(RepairEvidenceFixture.SOURCE, "v1")));
            var edition = books.freeze(701, plan);
            firstEdition = edition.editionId();
            assertEquals(Origin.REVIEW, edition.chapterEvidence().get(0).origin());
            assertEquals(original, edition.chapterEvidence().get(0).operationId());
            var updated = new BookManuscript(plan.bookId(), plan.title(), plan.glossary(), chapters,
                    List.of(new SourceRevision(RepairEvidenceFixture.SOURCE, "v2")));
            assertEquals(Code.SOURCE_CHANGED, books.check(701, updated).issues().get(0).code());
            var second = new RepairEvidenceFixture("audit", draftId, 1, claim, claim, "v2", "新版试验录：" + claim, claim);
            assertNotEquals(original, archive.save(new SaveDraftReviewRequest(draftId, 1, 701, second.inputJson(), second.reportJson())));
            assertNull(archive.findApproved(draftId, 701, 1, approval));
            assertThrows(IllegalArgumentException.class, () -> archive.save(approved));
            assertTrue(books.check(701, updated).ready());
            assertEquals(1, drafts.getDraftDetail(draftId).getCurrentVersionNo());
            assertEquals(1, candidateCount(new JdbcTemplate(datasource), draftId));

            String latestArchive = books.check(701, updated).chapterEvidence().get(0).operationId();
            String operation = UUID.randomUUID().toString();
            var unusedRepair = new RepairEvidenceFixture(operation, draftId, 1, claim, claim,
                    "v3", "未采用候选的证据：" + claim, claim);
            drafts.startDraftRepair(new StartDraftRepairRequest(draftId, 1, operation, unusedRepair.inputJson()));
            var unusedCandidate = new CreateDraftVersionRequest();
            unusedCandidate.setDraftId(draftId);
            unusedCandidate.setBaseVersionNo(1);
            unusedCandidate.setSourceType("OPTIMIZE");
            unusedCandidate.setTitle("消费");
            unusedCandidate.setContent(claim);
            int abandoned = drafts.finishDraftRepair(new FinishDraftRepairRequest(draftId, operation,
                    unusedRepair.resultJson(), unusedCandidate)).candidateVersionNo();

            int renamed = candidate(drafts, draftId, 1, "改了标题", claim);
            adopt(drafts, draftId, 1, renamed);
            var titleChanged = auditPlan(draftId, renamed, "v2");
            assertEquals(Code.EVIDENCE_REVIEW_REQUIRED, books.check(701, titleChanged).issues().get(0).code());
            assertThrows(IllegalArgumentException.class, () -> adopt(drafts, draftId, 1, abandoned));

            int restored = candidate(drafts, draftId, renamed, "消费", claim);
            adopt(drafts, draftId, renamed, restored);
            assertThrows(IllegalArgumentException.class, () -> archive.save(old));
            var restoredPlan = auditPlan(draftId, restored, "v2");
            var carried = books.freeze(701, restoredPlan).chapterEvidence().get(0);
            assertEquals(latestArchive, carried.operationId());
            assertEquals(restored, carried.versionNo());
            assertEquals(1, carried.reviewedVersionNo());
            assertEquals(claim, carried.claims().get(0).claim());
            assertEquals(Code.SOURCE_CHANGED, books.check(701, auditPlan(draftId, restored, "v3")).issues().get(0).code());

            int amended = candidate(drafts, draftId, restored, "消费", claim + " 这里改用不同的负载口径。");
            adopt(drafts, draftId, restored, amended);
            int unchangedAmendment = candidate(drafts, draftId, amended, "消费", claim + " 这里改用不同的负载口径。");
            adopt(drafts, draftId, amended, unchangedAmendment);
            var current = auditPlan(draftId, unchangedAmendment, "v2");
            var pending = books.check(701, current);
            assertTrue(pending.chapterEvidence().isEmpty());
            assertEquals(List.of(new Issue(Code.EVIDENCE_REVIEW_REQUIRED, "consumer", Integer.toString(draftId),
                    "1", Integer.toString(unchangedAmendment))), pending.issues());
            assertThrows(IllegalArgumentException.class, () -> books.freeze(701, current));

            var refreshed = new RepairEvidenceFixture("audit", draftId, unchangedAmendment, claim, claim,
                    "v2", "新版试验录：" + claim, claim);
            archive.save(new SaveDraftReviewRequest(draftId, unchangedAmendment, 701, refreshed.inputJson(), refreshed.reportJson()));
            assertEquals(unchangedAmendment, books.freeze(701, current).chapterEvidence().get(0).reviewedVersionNo());

            int removed = candidate(drafts, draftId, unchangedAmendment, "消费", "先来看看消费机制。");
            adopt(drafts, draftId, unchangedAmendment, removed);
            var noClaimsPlan = auditPlan(draftId, removed, "v2");
            assertFalse(books.check(701, noClaimsPlan).ready());
            var noFindings = (ObjectNode) new ObjectMapper().readTree(refreshed.reportJson());
            noFindings.put("baseVersionNo", removed).putArray("findings");
            archive.save(new SaveDraftReviewRequest(draftId, removed, 701, refreshed.inputJson(), noFindings.toString()));
            assertTrue(books.freeze(701, noClaimsPlan).chapterEvidence().isEmpty());
        }
        new JdbcTemplate(datasource).update("""
                UPDATE article_book_edition
                SET manifest_json = JSON_REMOVE(manifest_json, '$.chapterEvidence[0].reviewedVersionNo')
                WHERE id = ?
                """, firstEdition);
        try (var restarted = serviceContext(datasource)) {
            var books = restarted.getBean(BookManuscriptService.class);
            var original = books.getEdition(701, firstEdition).chapterEvidence().get(0);
            assertEquals(1, original.reviewedVersionNo());
            assertEquals("v1", original.claims().get(0).evidence().get(0).version());
        }
    }

    @Test
    void freezesCorrectedFactsAndReplaysTheirAnchorsAfterAnotherAdoption() throws Exception {
        var datasource = datasource();
        new ResourceDatabasePopulator(new ClassPathResource("db/migrate-draft-repair-run.sql"),
                new ClassPathResource("db/migrate-book-edition.sql")).execute(datasource);
        String editionId;
        BookManuscript corrected;
        try (var context = serviceContext(datasource)) {
            var drafts = context.getBean(DraftService.class);
            var books = context.getBean(BookManuscriptService.class);
            String firstClaim = "固定负载下 P95 延迟为 40 ms。";
            String secondClaim = "汇总表中的 P95 延迟为 45 ms。";
            int first = createChapter(drafts, "实验", firstClaim);
            int second = createChapter(drafts, "汇总", secondClaim);
            var firstChapter = factChapter("experiment", first, 1, "40", firstClaim);
            var conflict = new BookManuscript("facts", "延迟实验", List.of(), List.of(firstChapter,
                    factChapter("summary", second, 1, "45", secondClaim)));
            assertEquals(1, books.check(701, conflict).factConflicts().size());
            assertThrows(IllegalArgumentException.class, () -> books.freeze(701, conflict));
            assertTrue(books.check(702, conflict).factConflicts().isEmpty());

            String correctedClaim = "汇总表中的 P95 延迟为 40.0 ms。";
            int next = candidate(drafts, second, 1, "汇总", correctedClaim);
            adopt(drafts, second, 1, next);
            corrected = new BookManuscript("facts", "延迟实验", List.of(), List.of(firstChapter,
                    factChapter("summary", second, next, "40.0", correctedClaim)));
            editionId = books.freeze(701, corrected).editionId();

            int newer = candidate(drafts, second, next, "汇总", "重写汇总。");
            adopt(drafts, second, next, newer);
            assertFalse(books.check(701, corrected).ready());
        }
        try (var restarted = serviceContext(datasource)) {
            var books = restarted.getBean(BookManuscriptService.class);
            var frozen = books.getEdition(701, editionId);
            assertEquals(corrected, frozen.manuscript());
            assertEquals("汇总表中的 P95 延迟为 40.0 ms。",
                    frozen.manuscript().chapters().get(1).facts().get(0).quote());
        }
    }

    private Chapter factChapter(String chapterId, int draftId, int version, String value, String claim) {
        var observation = new FactObservation("p95-latency", "fixed", "ms", value, version, 0, claim.length(), claim);
        return new Chapter(chapterId, chapterId, draftId, version, null, null, List.of(observation));
    }

    private BookManuscript auditPlan(int draftId, int versionNo, String sourceVersion) {
        return new BookManuscript("queue-audit", "固定负载", List.of(),
                List.of(new Chapter("consumer", "消费", draftId, versionNo, null, null)),
                List.of(new SourceRevision(RepairEvidenceFixture.SOURCE, sourceVersion)));
    }

    private int candidate(DraftService drafts, int draftId, int baseVersion, String title, String content) {
        var request = new CreateDraftVersionRequest();
        request.setDraftId(draftId);
        request.setBaseVersionNo(baseVersion);
        request.setSourceType("OPTIMIZE");
        request.setTitle(title);
        request.setContent(content);
        return drafts.createDraftVersion(request).getVersionNo();
    }

    private void adopt(DraftService drafts, int draftId, int baseVersion, int versionNo) {
        var request = new DraftVersionAdoptRequest();
        request.setDraftId(draftId);
        request.setBaseVersionNo(baseVersion);
        request.setVersionNo(versionNo);
        drafts.adoptVersion(request);
    }

    private int createChapter(DraftService drafts, String title, String content) {
        var request = new CreateDraftRequest();
        request.setUserId(701);
        request.setTitle(title);
        request.setContent(content);
        request.setSourceType("CREATE");
        return drafts.createDraft(request).getDraftId();
    }

    private int candidateCount(JdbcTemplate sql, int draftId) {
        return sql.queryForObject("SELECT COUNT(*) FROM article_draft_version WHERE draft_id = ?", Integer.class, draftId);
    }

    private AnnotationConfigApplicationContext serviceContext(DriverManagerDataSource datasource) throws Exception {
        new ResourceDatabasePopulator(new ClassPathResource("db/migrate-draft-review.sql"),
                new ClassPathResource("db/migrate-project-candidate-confirmation.sql")).execute(datasource);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(datasource);
        factory.setConfiguration(new MybatisConfiguration());
        var sessions = factory.getObject();
        var configuration = sessions.getConfiguration();
        configuration.addMapper(ArticleDraftMapper.class);
        configuration.addMapper(ArticleDraftVersionMapper.class);
        configuration.addMapper(ArticleDraftRepairRunMapper.class);
        configuration.addMapper(ArticleDraftReviewMapper.class);
        configuration.addMapper(ArticleBookEditionMapper.class);
        configuration.addMapper(ArticleMapper.class);
        configuration.addMapper(ArticleInfoMapper.class);
        configuration.addMapper(ArticleReviewLogMapper.class);
        var template = new SqlSessionTemplate(sessions);
        var context = new AnnotationConfigApplicationContext();
        context.register(Transactions.class);
        context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(datasource));
        context.registerBean(WorkspaceArticleProjection.class, () -> org.mockito.Mockito.mock(WorkspaceArticleProjection.class));
        context.registerBean(DraftService.class, () -> new DraftServiceImpl(template.getMapper(ArticleDraftMapper.class),
                template.getMapper(ArticleDraftVersionMapper.class), template.getMapper(ArticleDraftRepairRunMapper.class),
                context.getBean(WorkspaceArticleProjection.class)));
        context.registerBean(AuthorTagService.class, () -> mock(AuthorTagService.class));
        context.registerBean(ArticleMapper.class, () -> template.getMapper(ArticleMapper.class));
        context.registerBean(InteractionClient.class, () -> mock(InteractionClient.class));
        context.registerBean(UserClient.class, () -> mock(UserClient.class));
        context.registerBean(SystemTagService.class, () -> mock(SystemTagService.class));
        context.registerBean(ArticleService.class, () -> new ArticleServiceImpl(context.getBean(ArticleMapper.class),
                template.getMapper(ArticleInfoMapper.class), template.getMapper(ArticleReviewLogMapper.class),
                context.getBean(InteractionClient.class), context.getBean(UserClient.class), mock(ArticleTagService.class),
                context.getBean(AuthorTagService.class), context.getBean(SystemTagService.class), context.getBean(DraftService.class)));
        context.registerBean(BookManuscriptService.class, () -> new BookManuscriptService(
                template.getMapper(ArticleDraftMapper.class), template.getMapper(ArticleBookEditionMapper.class),
                new BookEvidenceTrace(template.getMapper(ArticleDraftRepairRunMapper.class),
                        template.getMapper(ArticleDraftReviewMapper.class), template.getMapper(ArticleDraftVersionMapper.class))));
        context.registerBean(DraftReviewArchive.class, () -> new DraftReviewArchive(
                template.getMapper(ArticleDraftMapper.class), template.getMapper(ArticleDraftReviewMapper.class)));
        context.refresh();
        return context;
    }

    @Configuration
    @EnableTransactionManagement
    static class Transactions {
    }
}
