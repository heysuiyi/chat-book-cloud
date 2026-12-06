package com.putl.interactionservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.ArticleListVO;
import com.putl.interactionservice.controller.UserFootController;
import com.putl.interactionservice.mapper.ArticleStatMapper;
import com.putl.interactionservice.mapper.UserFootMapper;
import com.putl.interactionservice.service.HotArticleRankService;
import com.putl.userservice.api.UserClient;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.mybatis.config.MybatisPlusConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@EnabledIfEnvironmentVariable(named = "INTERACTION_HISTORY_MYSQL_URL", matches = ".+")
class HistoryReadOrderMysqlTest {
    @Test
    void migrationAndBrowseKeepHistorySeparateFromOtherActivity() throws Exception {
        var source = new DriverManagerDataSource(System.getenv("INTERACTION_HISTORY_MYSQL_URL"),
                System.getenv("INTERACTION_HISTORY_MYSQL_USER"), System.getenv("INTERACTION_HISTORY_MYSQL_PASSWORD"));
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE user_foot (
                    id INT PRIMARY KEY AUTO_INCREMENT, user_id INT NOT NULL, document_id INT NOT NULL,
                    document_type INT NOT NULL, document_user_id INT NOT NULL, read_stat INT DEFAULT 0,
                    comment_stat INT DEFAULT 0, praise_stat INT DEFAULT 0, collection_stat INT DEFAULT 0,
                    create_time DATETIME, update_time DATETIME ON UPDATE CURRENT_TIMESTAMP,
                    UNIQUE(user_id, document_id, document_type)
                )
                """);
        jdbc.update("""
                INSERT INTO user_foot (user_id, document_id, document_type, document_user_id,
                    read_stat, create_time, update_time)
                VALUES (7, 42, 1, 5, 1, '2025-01-01 12:00:00', '2025-01-01 13:00:00'),
                       (7, 84, 1, 5, 1, '2025-01-01 12:00:00', '2025-01-01 14:00:00'),
                       (8, 42, 1, 5, 1, '2025-01-01 12:00:00', '2025-01-01 15:00:00')
                """);
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-interaction-last-read-time.sql"));
        migration.execute(source);

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(new MybatisPlusConfig().mybatisPlusInterceptor());
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(UserFootMapper.class);
        var feet = new SqlSessionTemplate(sessions).getMapper(UserFootMapper.class);
        var articles = mock(ArticleClient.class);
        when(articles.selectIds(anyList())).thenReturn(CommonResult.success(List.of(
                ArticleListVO.builder().id(84).title("另一篇").build(),
                ArticleListVO.builder().id(42).title("重读的文章").build())));
        var stats = mock(ArticleStatMapper.class);
        var service = new UserFootServiceImpl(feet, articles, mock(UserClient.class), stats,
                mock(HotArticleRankService.class));
        var mvc = MockMvcBuilders.standaloneSetup(new UserFootController(service)).build();

        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            assertThat(readTime(jdbc, 7, 42)).isEqualTo(LocalDateTime.parse("2025-01-01T13:00:00"));
            assertThat(jdbc.queryForObject("SELECT update_time FROM user_foot WHERE user_id=7 AND document_id=42",
                    LocalDateTime.class)).isEqualTo(LocalDateTime.parse("2025-01-01T13:00:00"));
            jdbc.update("""
                    UPDATE user_foot SET collection_stat=1, update_time='2025-01-01 16:00:00'
                    WHERE user_id=7 AND document_id=42
                    """);
            migration.execute(source);
            mvc.perform(get("/interaction/foot/history-page").param("page", "1").param("size", "1"))
                    .andExpect(jsonPath("$.data.items[0].id").value(84))
                    .andExpect(jsonPath("$.data.hasMore").value(true));

            mvc.perform(post("/interaction/foot/browse").param("articleId", "42").param("userId", "8"))
                    .andExpect(content().string("true"));
            mvc.perform(get("/interaction/foot/history-page").param("page", "1").param("size", "1"))
                    .andExpect(jsonPath("$.data.items[0].id").value(42))
                    .andExpect(jsonPath("$.data.hasMore").value(true));
            assertThat(readTime(jdbc, 8, 42)).isEqualTo(LocalDateTime.parse("2025-01-01T15:00:00"));
            assertThat(jdbc.queryForObject("SELECT update_time FROM user_foot WHERE user_id=7 AND document_id=42",
                    LocalDateTime.class)).isEqualTo(LocalDateTime.parse("2025-01-01T16:00:00"));
            verifyNoInteractions(stats);
        } finally {
            UserContext.remove();
        }
    }

    private LocalDateTime readTime(JdbcTemplate jdbc, int userId, int articleId) {
        return jdbc.queryForObject("SELECT last_read_time FROM user_foot WHERE user_id=? AND document_id=?",
                LocalDateTime.class, userId, articleId);
    }
}
