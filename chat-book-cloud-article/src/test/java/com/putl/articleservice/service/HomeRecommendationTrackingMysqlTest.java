package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.MatchedReaderTaskVO;
import com.putl.articleservice.controller.vo.MatchedTopicVO;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper.ArticleImpressions;
import com.putl.articleservice.model.HomeRecommendationPage;
import com.putl.articleservice.model.HomeRecommendationPage.Source;
import com.putl.articleservice.utils.PageResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.putl.articleservice.service.ArticleRecommendationTracking.Event.CLICK;
import static com.putl.articleservice.service.ArticleRecommendationTracking.Event.IMPRESSION;
import static com.putl.articleservice.service.ArticleRecommendationTracking.Event.QUALIFIED_READ;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "ARTICLE_RECOMMENDATION_MYSQL_URL", matches = ".+")
class HomeRecommendationTrackingMysqlTest {

    @Test
    void persistsReturnExposureAndClickIndependentlyWithinEachBatch() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getenv("ARTICLE_RECOMMENDATION_MYSQL_URL"),
                System.getenv("ARTICLE_RECOMMENDATION_MYSQL_USER"), System.getenv("ARTICLE_RECOMMENDATION_MYSQL_PASSWORD"));
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-article-home-recommendation.sql"));
        migration.execute(dataSource);
        migration.execute(dataSource);
        var qualifiedReadMigration = new ResourceDatabasePopulator(
                new ClassPathResource("db/migrate-article-home-recommendation-read.sql"));
        qualifiedReadMigration.execute(dataSource);
        qualifiedReadMigration.execute(dataSource);
        var surfaceMigration = new ResourceDatabasePopulator(
                new ClassPathResource("db/migrate-article-recommendation-surface.sql"));
        surfaceMigration.execute(dataSource);
        surfaceMigration.execute(dataSource);
        var db = new JdbcTemplate(dataSource);
        UUID legacyBatch = UUID.randomUUID();
        db.update("""
                INSERT INTO article_home_recommendation_item (recommendation_id, article_id, page_no, page_position)
                VALUES (?, 714, 1, 1)
                """, legacyBatch.toString());
        var sourceMigration = new ResourceDatabasePopulator(
                new ClassPathResource("db/migrate-article-home-candidate-source.sql"));
        sourceMigration.execute(dataSource);
        sourceMigration.execute(dataSource);

        var configuration = new MybatisConfiguration();
        configuration.addMapper(HomeRecommendationMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(HomeRecommendationMapper.class);
        var tracking = new ArticleRecommendationTracking(mapper);
        var articles = List.of(ArticleListVO.builder().id(17).build(), ArticleListVO.builder().id(42).build());
        var page = new HomeRecommendationPage(articles, 2L, Map.of(17, Source.FOLLOWED_AUTHOR, 42, Source.FOLLOWED_TOPIC),
                Map.of());
        UUID batch = tracking.recordHomePage(3, page).recommendationId();
        UUID otherBatch = tracking.recordHomePage(4, new HomeRecommendationPage(articles, 2L,
                Map.of(17, Source.PUBLIC, 42, Source.PUBLIC), Map.of())).recommendationId();
        var topic = new MatchedTopicVO(7, "TOPIC_REDIS", "Redis");
        var task = new MatchedReaderTaskVO(8, "READER_TASK_DO", "完成操作");
        var related = new PageResult<>(List.of(ArticleListVO.builder().id(17).build(),
                ArticleListVO.builder().id(42).matchedTopics(List.of(topic)).build(),
                ArticleListVO.builder().id(99).matchedTopics(List.of(topic)).matchedReaderTasks(List.of(task)).build()), 3L);
        UUID relatedBatch = tracking.recordRelatedPage(50, null, related).recommendationId();
        assertThat(batch).isNotNull().isNotEqualTo(otherBatch);
        assertThat(otherBatch).isNotNull();
        assertThat(relatedBatch).isNotNull();

        try {
            assertThat(item(db, legacyBatch, 714)).containsEntry("candidate_source", null);
            var returned = item(db, batch, 17);
            assertThat(returned.get("page_no")).isEqualTo(3);
            assertThat(returned.get("page_position")).isEqualTo(1);
            assertThat(returned.get("returned_at")).isNotNull();
            assertThat(returned.get("impression_at")).isNull();
            assertThat(returned.get("clicked_at")).isNull();
            assertThat(returned.get("surface")).isEqualTo("HOME");
            assertThat(returned.get("candidate_source")).isEqualTo("FOLLOWED_AUTHOR");
            var lookback = LocalDateTime.now().minusDays(7);
            assertThat(mapper.countVisibleImpressions(List.of(17, 42), lookback)).isEmpty();

            tracking.recordEvent(batch, 42, CLICK);
            var quickClick = item(db, batch, 42);
            assertThat(quickClick.get("page_position")).isEqualTo(2);
            assertThat(quickClick.get("candidate_source")).isEqualTo("FOLLOWED_TOPIC");
            assertThat(quickClick.get("clicked_at")).isNotNull();
            assertThat(quickClick.get("impression_at")).isNull();
            assertThat(quickClick.get("qualified_read_at")).isNull();

            tracking.recordEvent(batch, 17, IMPRESSION);
            tracking.recordEvent(batch, 17, QUALIFIED_READ);
            tracking.recordEvent(batch, 17, CLICK);
            var seenAndClicked = item(db, batch, 17);
            assertThat(seenAndClicked.get("impression_at")).isNotNull();
            assertThat(seenAndClicked.get("clicked_at")).isNotNull();
            assertThat(seenAndClicked.get("qualified_read_at")).isNotNull();
            tracking.recordEvent(otherBatch, 17, IMPRESSION);
            db.update("""
                UPDATE article_home_recommendation_item SET returned_at = ?
                WHERE recommendation_id = ? AND article_id = ?
                """, Timestamp.valueOf(lookback.minusDays(1)), otherBatch.toString(), 17);
            tracking.recordEvent(relatedBatch, 17, IMPRESSION);
            tracking.recordEvent(relatedBatch, 42, QUALIFIED_READ);
            tracking.recordEvent(relatedBatch, 42, CLICK);
            tracking.recordEvent(relatedBatch, 99, IMPRESSION);
            tracking.recordEvent(relatedBatch, 99, CLICK);
            tracking.recordEvent(relatedBatch, 99, QUALIFIED_READ);
            var relatedRead = item(db, relatedBatch, 99);
            assertThat(relatedRead).containsEntry("surface", "RELATED_ARTICLE")
                    .containsEntry("source_article_id", 50).containsEntry("explanation", "TOPIC_AND_TASK")
                    .containsEntry("candidate_source", null)
                    .containsEntry("page_no", 1).containsEntry("page_position", 3);
            assertThat(relatedRead.get("qualified_read_at")).isNotNull();
            assertThat(item(db, batch, 42).get("qualified_read_at")).isNull();
            assertThat(mapper.countVisibleImpressions(List.of(17, 42, 99), lookback))
                    .containsExactly(new ArticleImpressions(17, 1L));

            String report = new ClassPathResource("db/diagnostics/article-related-recommendation-explanations.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
            var explanations = db.queryForList(report);
            assertThat(explanations).extracting(row -> row.get("explanation"))
                    .containsExactly("NONE", "TOPIC", "TOPIC_AND_TASK");
            assertThat(explanations).extracting(row -> row.get("visible_items")).containsExactly(1L, 0L, 1L);
            assertThat(explanations).extracting(row -> row.get("visible_and_clicked")).containsExactly(0L, 0L, 1L);
            assertThat(explanations).extracting(row -> row.get("clicked_and_read")).containsExactly(0L, 1L, 1L);
            assertThat(explanations).extracting(row -> row.get("click_to_read_pct"))
                    .containsExactly(null, new java.math.BigDecimal("100.00"), new java.math.BigDecimal("100.00"));
            assertThat(explanations).extracting(row -> row.get("visible_to_read_pct"))
                    .containsExactly(new java.math.BigDecimal("0.00"), null, new java.math.BigDecimal("100.00"));

            String sourceReport = new ClassPathResource("db/diagnostics/article-home-recommendation-candidate-sources.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
            var sources = db.queryForList(sourceReport);
            assertThat(sources).extracting(row -> row.get("source"))
                    .containsExactly("FOLLOWED_AUTHOR", "FOLLOWED_TOPIC", "PUBLIC", "UNATTRIBUTED");
            assertThat(sources).extracting(row -> row.get("returned_items")).containsExactly(1L, 1L, 1L, 1L);
            assertThat(sources).extracting(row -> row.get("visible_items")).containsExactly(1L, 0L, 0L, 0L);
            assertThat(sources).extracting(row -> row.get("clicked_items")).containsExactly(1L, 1L, 0L, 0L);
            assertThat(sources).extracting(row -> row.get("qualified_read_items")).containsExactly(1L, 0L, 0L, 0L);
            assertThat(sources).extracting(row -> row.get("visible_to_read_pct"))
                    .containsExactly(new java.math.BigDecimal("100.00"), null, null, null);

            var firstEvent = Timestamp.valueOf("2026-01-01 12:00:00");
            db.update("""
                UPDATE article_home_recommendation_item SET impression_at = ?, clicked_at = ?, qualified_read_at = ?
                WHERE recommendation_id = ? AND article_id = ?
                """, firstEvent, firstEvent, firstEvent, batch.toString(), 17);
            var beforeRetry = item(db, batch, 17);
            tracking.recordEvent(batch, 17, CLICK);
            tracking.recordEvent(batch, 17, IMPRESSION);
            tracking.recordEvent(batch, 99, CLICK);
            tracking.recordEvent(batch, 17, QUALIFIED_READ);
            tracking.recordEvent(batch, 99, QUALIFIED_READ);
            tracking.recordEvent(relatedBatch, 99, QUALIFIED_READ);
            assertThat(item(db, batch, 17)).isEqualTo(beforeRetry);
            assertThat(item(db, relatedBatch, 99)).isEqualTo(relatedRead);
            assertThat(item(db, otherBatch, 17).get("clicked_at")).isNull();
            assertThat(item(db, otherBatch, 17).get("qualified_read_at")).isNull();
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM article_home_recommendation_item WHERE recommendation_id = ?
                """, Integer.class, batch.toString())).isEqualTo(2);
        } finally {
            db.update("DELETE FROM article_home_recommendation_item WHERE recommendation_id IN (?, ?, ?, ?)",
                    batch.toString(), otherBatch.toString(), relatedBatch.toString(), legacyBatch.toString());
        }
    }

    private Map<String, Object> item(JdbcTemplate db, UUID batchId, int articleId) {
        return db.queryForMap("""
            SELECT surface, source_article_id, explanation, candidate_source, page_no, page_position,
                   returned_at, impression_at, clicked_at, qualified_read_at
            FROM article_home_recommendation_item WHERE recommendation_id = ? AND article_id = ?
            """, batchId.toString(), articleId);
    }
}
