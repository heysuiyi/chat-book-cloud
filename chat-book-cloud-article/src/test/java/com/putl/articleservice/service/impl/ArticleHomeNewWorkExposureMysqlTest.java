package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "ARTICLE_NEW_WORK_MYSQL_URL", matches = ".+")
class ArticleHomeNewWorkExposureMysqlTest {

    @Test
    void measures_home_visibility_by_article_and_separates_unreturned_works() throws Exception {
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
        String gaps = new ClassPathResource("db/diagnostics/article-home-new-work-exposure-gaps.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        var configuration = new MybatisConfiguration();
        configuration.addMapper(ArticleMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        var articles = new SqlSessionTemplate(factory.getObject()).getMapper(ArticleMapper.class);

        assertThat(db.queryForMap(report))
                .containsEntry("recent_public_articles", 0L)
                .containsEntry("zero_impression_pct", null)
                .containsEntry("avg_minutes_to_first_impression", null)
                .containsEntry("zero_impression_within_24h_pct", null);
        assertThat(db.queryForList(gaps)).isEmpty();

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
                UPDATE article SET first_published_at = create_time, create_time = create_time - INTERVAL 30 DAY
                WHERE id = 2
                """);
            db.update("UPDATE article SET first_published_at = create_time, update_time = CURRENT_TIMESTAMP WHERE id = 6");
            var candidates = articles.selectHomeRecommendationCandidates(null, 4);
            assertThat(candidates).extracting(ArticleDO::getId).containsExactly(5, 3, 2, 1);
            assertThat(candidates.get(2).getFirstPublishedAt()).isAfter(candidates.get(2).getCreateTime());
            db.update("""
                INSERT INTO article_home_recommendation_item
                    (recommendation_id, article_id, surface, page_no, page_position,
                     returned_at, impression_at, clicked_at)
                SELECT event.batch_id, article.id, event.surface, event.page_no, event.page_position,
                       article.discovery_published_at + INTERVAL event.return_minute MINUTE,
                       article.discovery_published_at + INTERVAL event.impression_minute MINUTE,
                       article.discovery_published_at + INTERVAL event.click_minute MINUTE
                FROM article
                JOIN (
                    SELECT 'related' AS batch_id, 1 AS article_id, 'RELATED_ARTICLE' AS surface,
                           0 AS return_minute, 1 AS impression_minute, NULL AS click_minute,
                           1 AS page_no, 1 AS page_position
                    UNION ALL SELECT 'click-only', 2, 'HOME', 0, NULL, 2, 2, 6
                    UNION ALL SELECT 'second-return', 2, 'HOME', 15, NULL, NULL, 1, 2
                    UNION ALL SELECT 'before-publication', 2, 'HOME', -10, -5, NULL, 1, 1
                    UNION ALL SELECT 'earliest-return', 3, 'HOME', 0, 120, NULL, 1, 1
                    UNION ALL SELECT 'earliest-impression', 3, 'HOME', 10, 60, NULL, 1, 1
                    UNION ALL SELECT 'exactly-24-hours', 4, 'HOME', 1440, 1440, NULL, 1, 1
                    UNION ALL SELECT 'return-without-events', 1, 'HOME', 2880, NULL, NULL, 1, 1
                    UNION ALL SELECT 'future-return', 5, 'HOME', 120, 121, NULL, 1, 1
                    UNION ALL SELECT 'after-24-hours', 9, 'HOME', 1440, 1500, NULL, 1, 1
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

            assertThat(db.queryForList(gaps)).satisfiesExactly(
                    row -> assertThat(row).containsEntry("id", 2)
                            .containsEntry("first_day_gap", "RETURNED_WITHOUT_IMPRESSION")
                            .containsEntry("first_day_returned_items", 2L)
                            .containsEntry("first_return_page", 2).containsEntry("first_return_position", 6),
                    row -> assertThat(row).containsEntry("id", 1)
                            .containsEntry("first_day_gap", "NOT_RETURNED")
                            .containsEntry("first_day_returned_items", 0L)
                            .containsEntry("first_returned_at", null)
                            .containsEntry("first_return_page", null).containsEntry("first_return_position", null),
                    row -> assertThat(row).containsEntry("id", 9)
                            .containsEntry("first_day_gap", "RETURNED_WITHOUT_IMPRESSION"));

            // Together with article 5, 148 newer articles occupy the baseline ahead of articles 3 and 2.
            insertPublicArticles(db, 100, 247, -1);
            insertPublicArticles(db, 300, 355, -96);
            var sample = db.queryForList(gaps);
            assertThat(sample).hasSize(50);
            assertThat(sample.subList(0, 4)).extracting(row -> row.get("id")).containsExactly(2, 1, 9, 354);
            assertThat(((Number) sample.get(0).get("in_current_public_baseline")).intValue()).isEqualTo(1);
            assertThat(((Number) sample.get(1).get("in_current_public_baseline")).intValue()).isZero();
            assertThat(sample.get(49)).containsEntry("id", 308);
        });
    }

    private void insertPublicArticles(JdbcTemplate db, int startId, int endId, int hoursFromNow) {
        db.batchUpdate("""
            INSERT INTO article (id, user_id, status, create_time)
            VALUES (?, 1, 2, TIMESTAMPADD(HOUR, ?, CURRENT_TIMESTAMP))
            """, IntStream.range(startId, endId).mapToObj(id -> new Object[]{id, hoursFromNow}).toList());
    }
}
