package com.putl.articleservice.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "ARTICLE_TOPIC_COVERAGE_MYSQL_URL", matches = ".+")
class ArticleTopicCoverageMysqlTest {

    @Test
    void reports_public_topic_coverage_and_classifies_a_bounded_gap_sample() throws IOException {
        var dataSource = new DriverManagerDataSource(System.getenv("ARTICLE_TOPIC_COVERAGE_MYSQL_URL"),
                System.getenv("ARTICLE_TOPIC_COVERAGE_MYSQL_USER"), System.getenv("ARTICLE_TOPIC_COVERAGE_MYSQL_PASSWORD"));
        var db = new JdbcTemplate(dataSource);
        if (db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'article'
                """, Integer.class) == 0) {
            new ResourceDatabasePopulator(new ClassPathResource("db/create.sql")).execute(dataSource);
        }
        String coverage = reportSql("article-topic-coverage.sql");
        String gaps = reportSql("article-topic-gaps.sql");

        assertThat(db.queryForObject("SELECT COUNT(*) FROM article", Integer.class)).isZero();
        var empty = db.queryForList(coverage);
        assertThat(empty).hasSize(2);
        assertThat(row(empty, "ALL_PUBLIC", null))
                .containsEntry("public_articles", 0L).containsEntry("topic_coverage_pct", null);

        var transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            seedArticles(db);
            seedTopics(db);

            var rows = db.queryForList(coverage);
            assertThat(row(rows, "ALL_PUBLIC", null))
                    .containsEntry("public_articles", 157L)
                    .containsEntry("articles_with_active_topic", 3L)
                    .containsEntry("articles_with_public_topic_peer", 2L)
                    .containsEntry("articles_without_active_topic", 154L)
                    .containsEntry("topic_coverage_pct", new BigDecimal("1.91"));
            assertThat(row(rows, "RECENT_BASELINE", null))
                    .containsEntry("public_articles", 150L)
                    .containsEntry("articles_with_active_topic", 0L);
            assertThat(row(rows, "CATEGORY", 0))
                    .containsEntry("topic_coverage_pct", new BigDecimal("100.00"))
                    .containsEntry("peer_coverage_pct", new BigDecimal("66.67"));

            var sample = db.queryForList(gaps);
            assertThat(sample).hasSize(50);
            assertThat(sample.subList(0, 4)).extracting(item -> item.get("id"))
                    .containsExactly(7, 6, 5, 4);
            assertThat(sample.subList(0, 4)).extracting(item -> item.get("gap_reason"))
                    .containsExactly("NO_ACTIVE_TAGS", "AUTHOR_TAGS", "OTHER_SYSTEM_TAGS", "DISABLED_TOPIC");
        });
    }

    private void seedArticles(JdbcTemplate db) {
        db.update("""
            INSERT INTO article (id, user_id, category, status, moderation_id, create_time) VALUES
                (1, 1, 0, 2, NULL, '2026-12-01'), (2, 1, 0, 2, NULL, '2026-12-01'),
                (3, 1, 0, 2, NULL, '2026-12-01'), (4, 1, 1, 2, NULL, '2026-12-06'),
                (5, 1, 1, 2, NULL, '2026-12-06'), (6, 1, 1, 2, NULL, '2026-12-06'),
                (7, 1, 1, 2, NULL, '2026-12-06'), (8, 1, 0, 2, 1, '2026-12-06'),
                (9, 1, 0, 0, NULL, '2026-12-06')
            """);
        db.batchUpdate("""
            INSERT INTO article (id, user_id, category, status, create_time) VALUES (?, 1, 2, 2, '2026-12-05')
            """, IntStream.range(100, 250).mapToObj(id -> new Object[]{id}).toList());
    }

    private void seedTopics(JdbcTemplate db) {
        db.update("""
            INSERT INTO system_tag (id, name, code, dimension, status) VALUES
                (101, 'Shared', 'TEST_COVERAGE_SHARED', 'topic', 'ACTIVE'),
                (102, 'Single', 'TEST_COVERAGE_SINGLE', 'topic', 'ACTIVE'),
                (103, 'Disabled', 'TEST_COVERAGE_DISABLED', 'topic', 'DISABLED'),
                (104, 'Language', 'TEST_COVERAGE_LANGUAGE', 'language', 'ACTIVE'),
                (105, 'Additional', 'TEST_COVERAGE_ADDITIONAL', 'topic', 'ACTIVE')
            """);
        db.update("""
            INSERT INTO article_system_tag_rel (article_id, system_tag_id) VALUES
                (1, 101), (1, 105), (2, 101), (3, 102), (4, 103), (5, 104), (8, 102), (9, 102)
            """);
        db.update("INSERT INTO author_tag (id, name) VALUES (101, 'coverage-author-tag')");
        db.update("INSERT INTO article_author_tag_rel (article_id, author_tag_id) VALUES (6, 101)");
    }

    private Map<String, Object> row(List<Map<String, Object>> rows, String scope, Integer category) {
        return rows.stream()
                .filter(row -> scope.equals(row.get("scope_name"))
                        && (category == null || category.equals(((Number) row.get("category")).intValue())))
                .findFirst().orElseThrow();
    }

    private String reportSql(String name) throws IOException {
        return new ClassPathResource("db/diagnostics/" + name).getContentAsString(StandardCharsets.UTF_8);
    }
}
