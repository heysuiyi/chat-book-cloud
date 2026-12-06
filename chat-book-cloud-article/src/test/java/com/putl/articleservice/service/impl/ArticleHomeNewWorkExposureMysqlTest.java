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

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "ARTICLE_NEW_WORK_MYSQL_URL", matches = ".+")
class ArticleHomeNewWorkExposureMysqlTest {

    @Test
    void measures_home_visibility_by_article_and_separates_unreturned_works() throws IOException {
        var dataSource = new DriverManagerDataSource(System.getenv("ARTICLE_NEW_WORK_MYSQL_URL"),
                System.getenv("ARTICLE_NEW_WORK_MYSQL_USER"), System.getenv("ARTICLE_NEW_WORK_MYSQL_PASSWORD"));
        var db = new JdbcTemplate(dataSource);
        if (db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'article'
                """, Integer.class) == 0) {
            new ResourceDatabasePopulator(new ClassPathResource("db/create.sql")).execute(dataSource);
        }
        String report = new ClassPathResource("db/diagnostics/article-home-new-work-exposure.sql")
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(db.queryForMap(report))
                .containsEntry("recent_public_articles", 0L)
                .containsEntry("zero_impression_pct", null)
                .containsEntry("avg_minutes_to_first_impression", null)
                .containsEntry("zero_impression_within_24h_pct", null);

        var transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            db.update("""
                INSERT INTO article (id, user_id, status, moderation_id, create_time) VALUES
                    (1, 1, 2, NULL, CURRENT_TIMESTAMP - INTERVAL 2 DAY),
                    (2, 1, 2, NULL, CURRENT_TIMESTAMP - INTERVAL 2 DAY),
                    (3, 1, 2, NULL, CURRENT_TIMESTAMP - INTERVAL 2 DAY),
                    (4, 1, 2, NULL, CURRENT_TIMESTAMP - INTERVAL 3 DAY),
                    (5, 1, 2, NULL, CURRENT_TIMESTAMP - INTERVAL 1 HOUR),
                    (6, 1, 2, NULL, CURRENT_TIMESTAMP - INTERVAL 8 DAY),
                    (7, 1, 0, NULL, CURRENT_TIMESTAMP - INTERVAL 2 DAY),
                    (8, 1, 2, 1, CURRENT_TIMESTAMP - INTERVAL 2 DAY),
                    (9, 1, 2, NULL, CURRENT_TIMESTAMP - INTERVAL 3 DAY)
                """);
            db.update("""
                INSERT INTO article_home_recommendation_item
                    (recommendation_id, article_id, surface, page_no, page_position,
                     returned_at, impression_at, clicked_at)
                SELECT event.batch_id, article.id, event.surface, 1, 1,
                       article.create_time + INTERVAL event.return_minute MINUTE,
                       article.create_time + INTERVAL event.impression_minute MINUTE,
                       article.create_time + INTERVAL event.click_minute MINUTE
                FROM article
                JOIN (
                    SELECT 'related' AS batch_id, 1 AS article_id, 'RELATED_ARTICLE' AS surface,
                           0 AS return_minute, 1 AS impression_minute, NULL AS click_minute
                    UNION ALL SELECT 'click-only', 2, 'HOME', 0, NULL, 2
                    UNION ALL SELECT 'earliest-return', 3, 'HOME', 0, 120, NULL
                    UNION ALL SELECT 'earliest-impression', 3, 'HOME', 10, 60, NULL
                    UNION ALL SELECT 'exactly-24-hours', 4, 'HOME', 1440, 1440, NULL
                    UNION ALL SELECT 'return-without-events', 1, 'HOME', 2880, NULL, NULL
                    UNION ALL SELECT 'future-return', 5, 'HOME', 120, 121, NULL
                    UNION ALL SELECT 'after-24-hours', 9, 'HOME', 1440, 1500, NULL
                ) event ON event.article_id = article.id
                """);

            assertThat(db.queryForMap(report))
                    .containsEntry("recent_public_articles", 6L)
                    .containsEntry("not_returned_articles", 1L)
                    .containsEntry("returned_without_impression_articles", 2L)
                    .containsEntry("exposed_articles", 3L)
                    .containsEntry("zero_impression_pct", new BigDecimal("50.00"))
                    .containsEntry("avg_minutes_to_first_impression", new BigDecimal("1000.00"))
                    .containsEntry("articles_with_24h_observation", 5L)
                    .containsEntry("exposed_within_24h_articles", 2L)
                    .containsEntry("zero_impression_within_24h_pct", new BigDecimal("60.00"));
        });
    }
}
