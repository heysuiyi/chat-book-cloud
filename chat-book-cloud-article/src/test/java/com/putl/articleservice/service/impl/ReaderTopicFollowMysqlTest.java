package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.controller.vo.FollowedTopicVO;
import com.putl.articleservice.controller.vo.ReaderTopicOptionVO;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ReaderTopicFollowMapper;
import com.putl.articleservice.mapper.dto.FollowedTopicMatch;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.service.ReaderTopicFollowService;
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

@EnabledIfEnvironmentVariable(named = "ARTICLE_READER_TOPIC_MYSQL_URL", matches = ".+")
class ReaderTopicFollowMysqlTest {

    @Test
    void follows_only_active_topics_and_keeps_each_readers_choices_independent() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getenv("ARTICLE_READER_TOPIC_MYSQL_URL"),
                System.getenv("ARTICLE_READER_TOPIC_MYSQL_USER"), System.getenv("ARTICLE_READER_TOPIC_MYSQL_PASSWORD"));
        var db = new JdbcTemplate(dataSource);
        if (db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'system_tag'
                """, Integer.class) == 0) {
            new ResourceDatabasePopulator(new ClassPathResource("db/create.sql")).execute(dataSource);
        }
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-article-reader-topic-follow.sql"),
                new ClassPathResource("db/migrate-article-reader-not-interested.sql"));
        migration.execute(dataSource);
        migration.execute(dataSource);
        var configuration = new MybatisConfiguration();
        // Separate requests would not share a session cache across these JDBC catalog updates.
        configuration.setLocalCacheScope(LocalCacheScope.STATEMENT);
        configuration.addMapper(ReaderTopicFollowMapper.class);
        configuration.addMapper(ArticleMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        var sqlSession = new SqlSessionTemplate(factory.getObject());
        var follows = new ReaderTopicFollowService(sqlSession.getMapper(ReaderTopicFollowMapper.class));
        var articles = sqlSession.getMapper(ArticleMapper.class);

        var transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            db.update("""
                INSERT INTO system_tag (id, name, code, dimension, status) VALUES
                    (8001, 'Example topic', 'TEST_FOLLOW_TOPIC', 'topic', 'ACTIVE'),
                    (8002, 'Disabled topic', 'TEST_DISABLED_TOPIC', 'topic', 'DISABLED'),
                    (8003, 'Reader task', 'TEST_FOLLOW_TASK', 'reader_task', 'ACTIVE')
                """);
            assertThat(follows.listFollowedTopics(31)).isEmpty();
            follows.followTopic(31, 8001);
            follows.followTopic(32, 8001);
            var firstFollow = LocalDateTime.parse("2026-01-01T12:00:00");
            db.update("UPDATE article_reader_topic_follow SET create_time = ? WHERE user_id = 31", firstFollow);
            follows.followTopic(31, 8001);
            assertThat(db.queryForObject("""
                SELECT create_time FROM article_reader_topic_follow WHERE user_id = 31 AND system_tag_id = 8001
                """, LocalDateTime.class)).isEqualTo(firstFollow);
            assertThatThrownBy(() -> follows.followTopic(31, 8002)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> follows.followTopic(31, 8003)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> follows.followTopic(31, 8004)).isInstanceOf(BusinessException.class);
            assertThat(follows.listFollowedTopics(31))
                    .containsExactly(new FollowedTopicVO(8001, "TEST_FOLLOW_TOPIC", "Example topic"));
            assertThat(follows.listTopicOptions(31)).filteredOn(topic -> topic.id() >= 8001)
                    .containsExactly(new ReaderTopicOptionVO(8001, "Example topic", "", true));
            assertThat(follows.listTopicOptions(33)).filteredOn(topic -> topic.id() >= 8001)
                    .containsExactly(new ReaderTopicOptionVO(8001, "Example topic", "", false));

            verifyTopicRecall(db, follows, articles);

            db.update("UPDATE system_tag SET status = 'DISABLED' WHERE id = 8001");
            assertThat(follows.listFollowedTopics(31)).isEmpty();
            assertThat(follows.listTopicOptions(31)).noneMatch(topic -> topic.id() == 8001);
            follows.unfollowTopic(31, 8001);
            follows.unfollowTopic(31, 8001);
            db.update("UPDATE system_tag SET status = 'ACTIVE', name = 'Renamed topic' WHERE id = 8001");
            assertThat(follows.listFollowedTopics(31)).isEmpty();
            assertThat(follows.listFollowedTopics(32))
                    .containsExactly(new FollowedTopicVO(8001, "TEST_FOLLOW_TOPIC", "Renamed topic"));

            db.update("UPDATE system_tag SET dimension = 'reader_task' WHERE id = 8001");
            assertThat(follows.listFollowedTopics(32)).isEmpty();
            db.update("DELETE FROM system_tag WHERE id = 8001");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM article_reader_topic_follow WHERE system_tag_id = 8001",
                    Integer.class)).isZero();
        });
    }

    private void verifyTopicRecall(JdbcTemplate db, ReaderTopicFollowService follows, ArticleMapper articles) {
        db.update("INSERT INTO article (id, user_id, status) VALUES (8110, 9, 2)");
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM article WHERE id = 8110 AND discovery_published_at = create_time
                """, Integer.class)).isEqualTo(1);
        db.update("""
                INSERT INTO system_tag (id, name, code, dimension) VALUES
                    (8004, 'Example topic', 'TEST_SAME_NAME', 'topic'),
                    (8005, 'Another topic', 'TEST_ANOTHER_TOPIC', 'topic')
                """);
        db.update("""
                INSERT INTO article (id, user_id, status, moderation_id, create_time, first_published_at) VALUES
                    (8101, 9, 2, NULL, '2026-03-01', '2026-12-06 12:00:00'),
                    (8102, 9, 2, NULL, '2026-12-05', NULL),
                    (8103, 9, 2, NULL, '2026-12-04', NULL),
                    (8104, 9, 2, NULL, '2026-12-03', NULL),
                    (8105, 9, 2, NULL, '2026-12-06 13:00:00', NULL),
                    (8106, 9, 2, 1,    '2026-12-06 13:00:00', NULL),
                    (8107, 9, 0, NULL, '2026-12-06 13:00:00', NULL),
                    (8108, 9, 2, NULL, '2026-11-01', NULL),
                    (8109, 9, 2, NULL, '2026-12-07', NULL)
                """);
        db.update("""
                INSERT INTO article_system_tag_rel (article_id, system_tag_id) VALUES
                    (8101, 8001), (8101, 8005), (8102, 8001), (8103, 8001), (8104, 8005),
                    (8105, 8004), (8106, 8001), (8107, 8001), (8108, 8001), (8109, 8001)
                """);
        var now = LocalDateTime.parse("2026-12-06T16:00:00");
        var since = now.minusDays(14);
        follows.followTopic(41, 8001);
        follows.followTopic(41, 8005);

        assertThat(articles.selectFollowedTopicCandidates(41, since, now, 3)).extracting(ArticleDO::getId)
                .containsExactly(8101, 8102, 8103);
        assertThat(articles.selectFollowedTopicCandidates(42, since, now, 3)).isEmpty();

        db.update("""
                INSERT INTO system_tag (id, name, code, dimension, sort) VALUES
                    (8006, 'First topic', 'TEST_FIRST_DISPLAY_TOPIC', 'topic', -1)
                """);
        db.update("INSERT INTO article_system_tag_rel (article_id, system_tag_id) VALUES (8101, 8006)");
        follows.followTopic(41, 8006);
        assertThat(articles.selectMatchedFollowedTopics(41, List.of(8101, 8105)))
                .containsExactly(new FollowedTopicMatch(8101, 8006, "TEST_FIRST_DISPLAY_TOPIC", "First topic"),
                        new FollowedTopicMatch(8101, 8001, "TEST_FOLLOW_TOPIC", "Example topic"));
        assertThat(articles.selectMatchedFollowedTopics(42, List.of(8101))).isEmpty();
        follows.unfollowTopic(41, 8006);
        db.update("UPDATE system_tag SET name = 'Renamed match' WHERE id = 8005");
        assertThat(articles.selectMatchedFollowedTopics(41, List.of(8104)))
                .containsExactly(new FollowedTopicMatch(8104, 8005, "TEST_ANOTHER_TOPIC", "Renamed match"));

        follows.unfollowTopic(41, 8001);
        assertThat(articles.selectFollowedTopicCandidates(41, since, now, 3)).extracting(ArticleDO::getId)
                .containsExactly(8101, 8104);
        db.update("UPDATE system_tag SET status = 'DISABLED' WHERE id = 8005");
        assertThat(articles.selectFollowedTopicCandidates(41, since, now, 3)).isEmpty();
        assertThat(articles.selectMatchedFollowedTopics(41, List.of(8101, 8104))).isEmpty();
        db.update("UPDATE system_tag SET status = 'ACTIVE', dimension = 'reader_task' WHERE id = 8005");
        assertThat(articles.selectFollowedTopicCandidates(41, since, now, 3)).isEmpty();
    }
}
