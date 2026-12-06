package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.controller.vo.ArticleNotInterestedVO;
import com.putl.articleservice.exception.ArticleNotFoundException;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ArticleNotInterestedMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.service.ArticleNotInterestedService;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "ARTICLE_NOT_INTERESTED_MYSQL_URL", matches = ".+")
class ArticleNotInterestedMysqlTest {

    @Test
    void saves_once_per_reader_and_allows_undo_after_visibility_changes() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getenv("ARTICLE_NOT_INTERESTED_MYSQL_URL"),
                System.getenv("ARTICLE_NOT_INTERESTED_MYSQL_USER"), System.getenv("ARTICLE_NOT_INTERESTED_MYSQL_PASSWORD"));
        var db = new JdbcTemplate(dataSource);
        if (db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'article'
                """, Integer.class) == 0) {
            new ResourceDatabasePopulator(new ClassPathResource("db/create.sql")).execute(dataSource);
        }
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-article-reader-not-interested.sql"),
                new ClassPathResource("db/migrate-article-reader-not-interested-list.sql"));
        migration.execute(dataSource);
        migration.execute(dataSource);
        var configuration = new MybatisConfiguration();
        configuration.setLocalCacheScope(LocalCacheScope.STATEMENT);
        configuration.addMapper(ArticleNotInterestedMapper.class);
        configuration.addMapper(ArticleMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        var session = new SqlSessionTemplate(factory.getObject());
        var feedback = new ArticleNotInterestedService(session.getMapper(ArticleNotInterestedMapper.class));
        var articles = session.getMapper(ArticleMapper.class);

        var transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            verifyRecommendationFilters(db, feedback, articles);
            db.update("""
                INSERT INTO article (id, user_id, status, moderation_id) VALUES
                    (9001, 41, 2, NULL), (9002, 41, 0, NULL), (9003, 41, 2, 7), (9004, 41, 2, NULL)
                """);

            assertThatThrownBy(() -> feedback.markNotInterested(31, 9002)).isInstanceOf(ArticleNotFoundException.class);
            assertThatThrownBy(() -> feedback.markNotInterested(31, 9003)).isInstanceOf(ArticleNotFoundException.class);
            assertThatThrownBy(() -> feedback.markNotInterested(31, 9005)).isInstanceOf(ArticleNotFoundException.class);
            assertThat(feedback.isNotInterested(31, 9001)).isFalse();
            feedback.markNotInterested(31, 9001);
            feedback.markNotInterested(31, 9004);
            assertThat(feedback.isNotInterested(32, 9001)).isFalse();
            feedback.markNotInterested(32, 9001);

            var originalTime = LocalDateTime.parse("2026-01-01T12:00:00");
            db.update("UPDATE article_reader_not_interested SET create_time = ? WHERE user_id = 31 AND article_id = 9001",
                    originalTime);
            feedback.markNotInterested(31, 9001);
            assertThat(db.queryForObject("""
                SELECT create_time FROM article_reader_not_interested WHERE user_id = 31 AND article_id = 9001
                """, LocalDateTime.class)).isEqualTo(originalTime);

            db.update("UPDATE article SET status = 3, title = 'Private revision' WHERE id = 9001");
            db.update("UPDATE article SET title = 'Public article' WHERE id = 9004");
            db.update("UPDATE article_reader_not_interested SET create_time = ? WHERE user_id = 31 AND article_id = 9004",
                    originalTime);
            var firstPage = feedback.list(31, 1, 1);
            assertThat(firstPage.getTotal()).isEqualTo(2);
            assertThat(firstPage.getList()).containsExactly(new ArticleNotInterestedVO(9004, originalTime, true, "Public article"));
            var secondPage = feedback.list(31, 2, 1);
            assertThat(secondPage.getTotal()).isEqualTo(2);
            assertThat(secondPage.getList()).containsExactly(new ArticleNotInterestedVO(9001, originalTime, false, null));
            assertThat(feedback.list(31, Integer.MAX_VALUE, 100).getList()).isEmpty();
            assertThat(feedback.list(32, 1, 20).getList()).extracting(ArticleNotInterestedVO::articleId).containsExactly(9001);
            assertThat(feedback.list(33, 1, 20).getTotal()).isZero();
            db.update("UPDATE article SET moderation_id = 7 WHERE id = 9004");
            assertThat(feedback.list(31, 1, 1).getList())
                    .containsExactly(new ArticleNotInterestedVO(9004, originalTime, false, null));

            assertThat(feedback.isNotInterested(31, 9001)).isTrue();
            feedback.undo(31, 9001);
            feedback.undo(31, 9001);
            assertThat(feedback.isNotInterested(31, 9001)).isFalse();
            assertThat(feedback.list(31, 1, 1).getTotal()).isEqualTo(1);
            assertThat(feedback.isNotInterested(31, 9004)).isTrue();
            assertThat(feedback.isNotInterested(32, 9001)).isTrue();

            feedback.undo(31, 9004);
            assertThat(feedback.list(31, 1, 1).getTotal()).isZero();
            assertThat(db.queryForObject("SELECT moderation_id FROM article WHERE id = 9004", Integer.class))
                    .isEqualTo(7);

            db.update("DELETE FROM article WHERE id = 9001");
            assertThat(feedback.isNotInterested(32, 9001)).isFalse();
        });
    }

    private void verifyRecommendationFilters(JdbcTemplate db, ArticleNotInterestedService feedback, ArticleMapper articles) {
        var now = db.queryForObject("SELECT CURRENT_TIMESTAMP", LocalDateTime.class);
        var since = now.minusDays(14);
        db.update("""
                INSERT INTO article (id, user_id, status, create_time) VALUES
                    (9101, 43, 2, ?), (9102, 43, 2, ?)
                """, now, now);
        db.update("""
                INSERT INTO system_tag (id, name, code, dimension) VALUES
                    (9001, 'Feedback test topic', 'TEST_FEEDBACK_TOPIC', 'topic')
                """);
        db.update("""
                INSERT INTO article_system_tag_rel (article_id, system_tag_id) VALUES (9101, 9001), (9102, 9001)
                """);
        db.update("""
                INSERT INTO article_reader_topic_follow (user_id, system_tag_id) VALUES (51, 9001), (52, 9001)
                """);

        feedback.markNotInterested(51, 9102);
        assertThat(articles.selectHomeRecommendationCandidates(51, 1)).extracting(ArticleDO::getId)
                .containsExactly(9101);
        assertThat(articles.selectFollowedAuthorCandidates(51, List.of(43), since, 1)).extracting(ArticleDO::getId)
                .containsExactly(9101);
        assertThat(articles.selectFollowedTopicCandidates(51, since, now, 1)).extracting(ArticleDO::getId)
                .containsExactly(9101);
        assertThat(articles.selectHomeRecommendationCandidates(null, 1)).extracting(ArticleDO::getId)
                .containsExactly(9102);
        assertThat(articles.selectHomeRecommendationCandidates(52, 1)).extracting(ArticleDO::getId)
                .containsExactly(9102);

        feedback.undo(51, 9102);
        assertThat(articles.selectHomeRecommendationCandidates(51, 1)).extracting(ArticleDO::getId)
                .containsExactly(9102);
        assertThat(articles.selectFollowedAuthorCandidates(51, List.of(43), since, 1)).extracting(ArticleDO::getId)
                .containsExactly(9102);
        assertThat(articles.selectFollowedTopicCandidates(51, since, now, 1)).extracting(ArticleDO::getId)
                .containsExactly(9102);
    }
}
