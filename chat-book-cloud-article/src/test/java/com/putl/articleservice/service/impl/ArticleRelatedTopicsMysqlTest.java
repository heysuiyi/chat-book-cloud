package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.MatchedReaderTaskVO;
import com.putl.articleservice.controller.vo.MatchedTopicVO;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.service.AuthorTagService;
import com.putl.articleservice.service.SystemTagService;
import com.putl.interactionservice.api.InteractionClient;
import com.putl.userservice.api.UserClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "ARTICLE_TOPIC_MYSQL_URL", matches = ".+")
class ArticleRelatedTopicsMysqlTest {

    @Test
    void matches_by_active_catalog_identity_and_explains_only_shared_topics() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getenv("ARTICLE_TOPIC_MYSQL_URL"),
                System.getenv("ARTICLE_TOPIC_MYSQL_USER"), System.getenv("ARTICLE_TOPIC_MYSQL_PASSWORD"));
        var db = new JdbcTemplate(dataSource);
        if (db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'article'
                """, Integer.class) == 0) {
            new ResourceDatabasePopulator(new ClassPathResource("db/create.sql")).execute(dataSource);
        }
        var taskMigration = new ResourceDatabasePopulator(
                new ClassPathResource("db/migrate-article-reader-task-tags.sql"));
        taskMigration.execute(dataSource);
        taskMigration.execute(dataSource);
        assertThat(db.queryForList("""
                SELECT code FROM system_tag WHERE dimension = 'reader_task' AND code IN
                    ('READER_TASK_LEARN', 'READER_TASK_DO', 'READER_TASK_TROUBLESHOOT',
                     'READER_TASK_REFERENCE', 'READER_TASK_UNDERSTAND')
                """, String.class)).hasSize(5);
        Integer operationTaskId = db.queryForObject("SELECT id FROM system_tag WHERE code = 'READER_TASK_DO'", Integer.class);

        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(interceptor);
        factory.setMapperLocations(new ClassPathResource("mapper/ArticleMapper.xml"));
        var articles = new SqlSessionTemplate(factory.getObject()).getMapper(ArticleMapper.class);

        int base = ThreadLocalRandom.current().nextInt(1000000, 900000000);
        var authorTags = mock(AuthorTagService.class);
        var systemTags = mock(SystemTagService.class);
        String authorTag = "redis-" + base;
        when(authorTags.getArticleAuthorTags(base)).thenReturn(List.of(authorTag));
        var pages = new ArticlePagePageServiceImpl();
        ReflectionTestUtils.setField(pages, "articleMapper", articles);
        ReflectionTestUtils.setField(pages, "authorTagService", authorTags);
        ReflectionTestUtils.setField(pages, BaseAbstractArticle.class, "authorTagService", authorTags, AuthorTagService.class);
        ReflectionTestUtils.setField(pages, BaseAbstractArticle.class, "systemTagService", systemTags, SystemTagService.class);
        ReflectionTestUtils.setField(pages, BaseAbstractArticle.class, "userClient", mock(UserClient.class), UserClient.class);
        ReflectionTestUtils.setField(pages, BaseAbstractArticle.class, "interactionClient", mock(InteractionClient.class), InteractionClient.class);

        try {
            for (int offset = 0; offset <= 9; offset++) {
                db.update("INSERT INTO article (id, user_id, status, moderation_id, category) VALUES (?, 1, ?, ?, ?)",
                        base + offset, offset == 6 ? 0 : 2, offset == 5 ? 1 : null, offset >= 8 ? 1 : 4);
            }
            insertTag(db, base, "Redis", "TOPIC_REDIS_" + base, "topic", "ACTIVE");
            insertTag(db, base + 1, "Redis", "TOPIC_OTHER_" + base, "topic", "ACTIVE");
            insertTag(db, base + 2, "Expired", "TOPIC_DISABLED_" + base, "topic", "DISABLED");
            insertTag(db, base + 3, "Java", "LANGUAGE_JAVA_" + base, "language", "ACTIVE");
            attach(db, base, base, base + 2, base + 3);
            attach(db, base + 1, base, base + 3);
            attach(db, base + 2, base + 1);
            attach(db, base + 3, base + 2);
            attach(db, base + 4, base + 3);
            attach(db, base + 5, base);
            attach(db, base + 6, base);
            for (int offset : List.of(0, 1, 2, 4, 7, 8)) {
                attach(db, base + offset, operationTaskId);
            }
            db.update("INSERT INTO author_tag (id, name) VALUES (?, ?)", base, authorTag);
            db.update("INSERT INTO article_author_tag_rel (article_id, author_tag_id) VALUES (?, ?), (?, ?)",
                    base, base, base + 7, base);

            var first = pages.relatedPage(base, 1, 2);
            var second = pages.relatedPage(base, 2, 2);

            assertThat(first.getTotal()).isEqualTo(3L);
            assertThat(first.getList()).extracting(ArticleListVO::getId).containsExactly(base + 1, base + 7);
            assertThat(first.getList().get(0).getMatchedTopics())
                    .containsExactly(new MatchedTopicVO(base, "TOPIC_REDIS_" + base, "Redis"));
            assertThat(first.getList().get(0).getMatchedReaderTasks())
                    .containsExactly(new MatchedReaderTaskVO(operationTaskId, "READER_TASK_DO", "完成操作"));
            assertThat(first.getList().get(1).getMatchedTopics()).isNull();
            assertThat(first.getList().get(1).getMatchedReaderTasks()).isNull();
            assertThat(second.getList()).extracting(ArticleListVO::getId).containsExactly(base + 4);
            assertThat(second.getList().get(0).getMatchedTopics()).isNull();
            assertThat(second.getList().get(0).getMatchedReaderTasks()).isNull();
            assertThat(pages.relatedPage(base + 8, 1, 2).getList())
                    .extracting(ArticleListVO::getId).containsExactly(base + 9);
        } finally {
            db.update("DELETE FROM article WHERE id BETWEEN ? AND ?", base, base + 9);
            db.update("DELETE FROM system_tag WHERE id BETWEEN ? AND ?", base, base + 3);
            db.update("DELETE FROM author_tag WHERE id = ?", base);
        }
    }

    private void insertTag(JdbcTemplate db, int id, String name, String code, String dimension, String status) {
        db.update("INSERT INTO system_tag (id, name, code, dimension, status) VALUES (?, ?, ?, ?, ?)",
                id, name, code, dimension, status);
    }

    private void attach(JdbcTemplate db, int articleId, int... tagIds) {
        for (int tagId : tagIds) {
            db.update("INSERT INTO article_system_tag_rel (article_id, system_tag_id) VALUES (?, ?)", articleId, tagId);
        }
    }
}
