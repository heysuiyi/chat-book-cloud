package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.mapper.HomeRecommendationMapper;
import com.putl.articleservice.mapper.HomeRecommendationMapper.ArticleImpressions;
import com.putl.articleservice.utils.PageResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.putl.articleservice.service.HomeRecommendationTracking.Event.CLICK;
import static com.putl.articleservice.service.HomeRecommendationTracking.Event.IMPRESSION;
import static com.putl.articleservice.service.HomeRecommendationTracking.Event.QUALIFIED_READ;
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

        var configuration = new MybatisConfiguration();
        configuration.addMapper(HomeRecommendationMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(HomeRecommendationMapper.class);
        var tracking = new HomeRecommendationTracking(mapper);
        var db = new JdbcTemplate(dataSource);

        var page = new PageResult<>(List.of(ArticleListVO.builder().id(17).build(),
                ArticleListVO.builder().id(42).build()), 2L);
        UUID batch = tracking.recordReturnedPage(3, page).recommendationId();
        UUID otherBatch = tracking.recordReturnedPage(4, page).recommendationId();
        assertThat(batch).isNotNull().isNotEqualTo(otherBatch);
        assertThat(otherBatch).isNotNull();

        try {
            var returned = item(db, batch, 17);
            assertThat(returned.get("page_no")).isEqualTo(3);
            assertThat(returned.get("page_position")).isEqualTo(1);
            assertThat(returned.get("returned_at")).isNotNull();
            assertThat(returned.get("impression_at")).isNull();
            assertThat(returned.get("clicked_at")).isNull();
            var lookback = LocalDateTime.now().minusDays(7);
            assertThat(mapper.countVisibleImpressions(List.of(17, 42), lookback)).isEmpty();

            tracking.recordEvent(batch, 42, CLICK);
            var quickClick = item(db, batch, 42);
            assertThat(quickClick.get("page_position")).isEqualTo(2);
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
            assertThat(mapper.countVisibleImpressions(List.of(17, 42, 99), lookback))
                    .containsExactly(new ArticleImpressions(17, 1L));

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
            assertThat(item(db, batch, 17)).isEqualTo(beforeRetry);
            assertThat(item(db, otherBatch, 17).get("clicked_at")).isNull();
            assertThat(item(db, otherBatch, 17).get("qualified_read_at")).isNull();
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM article_home_recommendation_item WHERE recommendation_id = ?
                """, Integer.class, batch.toString())).isEqualTo(2);
        } finally {
            db.update("DELETE FROM article_home_recommendation_item WHERE recommendation_id IN (?, ?)",
                    batch.toString(), otherBatch.toString());
        }
    }

    private Map<String, Object> item(JdbcTemplate db, UUID batchId, int articleId) {
        return db.queryForMap("""
            SELECT page_no, page_position, returned_at, impression_at, clicked_at, qualified_read_at
            FROM article_home_recommendation_item WHERE recommendation_id = ? AND article_id = ?
            """, batchId.toString(), articleId);
    }
}
