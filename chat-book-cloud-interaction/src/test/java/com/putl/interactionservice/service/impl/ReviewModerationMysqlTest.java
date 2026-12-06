package com.putl.interactionservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.interactionservice.controller.ReviewAdminController;
import com.putl.interactionservice.mapper.ReviewMapper;
import com.putl.interactionservice.reading.CommentReadingService;
import com.putl.interactionservice.service.ReviewService;
import com.putl.interactionservice.service.UserFootService;
import com.putl.userservice.api.UserClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "REVIEW_MODERATION_MYSQL_URL", matches = ".+")
class ReviewModerationMysqlTest {
    @Test
    void checksTheCurrentStatusEvenWhenAnotherTransactionReadAnOlderOne() throws Exception {
        var source = new DriverManagerDataSource(System.getenv("REVIEW_MODERATION_MYSQL_URL"),
                System.getenv("REVIEW_MODERATION_MYSQL_USER"), System.getenv("REVIEW_MODERATION_MYSQL_PASSWORD"));
        var sql = new JdbcTemplate(source);
        int reviewId = -4810;
        String path = "/interaction/admin/review/" + reviewId;
        sql.update("INSERT INTO review (id, text_id, user_id, content) VALUES (?, 42, 7, '测试评论')", reviewId);

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(new MybatisConfiguration());
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(ReviewMapper.class);
        var reviews = new SqlSessionTemplate(sessions).getMapper(ReviewMapper.class);
        var transactions = new DataSourceTransactionManager(source);
        var executor = Executors.newSingleThreadExecutor();
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(Transactions.class);
            context.registerBean(DataSourceTransactionManager.class, () -> transactions);
            context.registerBean(ReviewMapper.class, () -> reviews);
            context.registerBean(ReviewService.class, () -> new ReviewServiceImpl(
                    reviews, mock(UserClient.class), mock(UserFootService.class), mock(CommentReadingService.class)));
            context.refresh();
            var mvc = MockMvcBuilders.standaloneSetup(new ReviewAdminController(context.getBean(ReviewService.class))).build();

            mvc.perform(put(path + "/hide")).andExpect(status().isOk());
            mvc.perform(delete(path).param("expectedStatus", "0"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(409));

            var snapshotTaken = new CountDownLatch(1);
            var deletionStarted = new CountDownLatch(1);
            var restore = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                assertThat(sql.queryForObject("SELECT status FROM review WHERE id = ?", Integer.class, reviewId))
                        .isEqualTo(2);
                snapshotTaken.countDown();
                await(deletionStarted);
                return context.getBean(ReviewService.class).restoreReview(reviewId);
            }));
            await(snapshotTaken);
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                assertThat(context.getBean(ReviewService.class).deleteReview(reviewId, 2))
                        .isEqualTo(ReviewService.ModerationResult.SUCCESS);
                deletionStarted.countDown();
            });
            assertThat(restore.get(5, TimeUnit.SECONDS)).isEqualTo(ReviewService.ModerationResult.CONFLICT);

            mvc.perform(put(path + "/restore")).andExpect(status().isConflict());
            mvc.perform(put(path + "/hide")).andExpect(status().isConflict());
            mvc.perform(delete(path).param("expectedStatus", "2")).andExpect(status().isOk());
            mvc.perform(put("/interaction/admin/review/-4811/hide"))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(404));
            assertThat(sql.queryForObject("SELECT status FROM review WHERE id = ?", Integer.class, reviewId))
                    .isEqualTo(1);
        } finally {
            executor.shutdownNow();
            sql.update("DELETE FROM review WHERE id = ?", reviewId);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    @Configuration
    @EnableTransactionManagement
    static class Transactions {}
}
