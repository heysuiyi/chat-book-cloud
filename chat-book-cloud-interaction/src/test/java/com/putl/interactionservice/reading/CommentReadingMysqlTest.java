package com.putl.interactionservice.reading;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.interactionservice.api.dto.CommentReading;
import com.putl.interactionservice.controller.vo.ReviewListVO;
import com.putl.interactionservice.entity.ReviewDO;
import com.putl.interactionservice.mapper.ReviewMapper;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "COMMENT_READING_MYSQL_URL", matches = ".+")
class CommentReadingMysqlTest {
    @Test
    void retriesOneQuestionAndPublishesOnlyItsValidatedReply() throws Exception {
        var source = new DriverManagerDataSource(System.getenv("COMMENT_READING_MYSQL_URL"),
                System.getenv("COMMENT_READING_MYSQL_USER"), System.getenv("COMMENT_READING_MYSQL_PASSWORD"));
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE review (id INT NOT NULL AUTO_INCREMENT PRIMARY KEY, text_id INT, user_id INT,
                    parent_id INT, content TEXT, status INT DEFAULT 0, create_time DATETIME, update_time DATETIME)
                """);
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-comment-reading.sql"));
        migration.execute(source);
        migration.execute(source);

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(new MybatisConfiguration());
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(ReviewMapper.class);
        sessions.getConfiguration().addMapper(ReadingTaskMapper.class);
        var template = new SqlSessionTemplate(sessions);
        var reviews = template.getMapper(ReviewMapper.class);
        var tasks = template.getMapper(ReadingTaskMapper.class);
        var article = mock(ReadingArticleClient.class);
        var agent = mock(ReadingAgentClient.class);
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        var reading = new CommentReadingService(tasks, reviews, article, agent, transactions, new ObjectMapper());
        ReflectionTestUtils.setField(reading, "secret", "local-test-secret");

        var root = insert(reviews, 0, "怎么理解批次？");
        var parent = insert(reviews, root.getId(), "这里讨论同一批次的规则。");
        var plain = insert(reviews, parent.getId(), "普通评论提到 @AI");
        var trigger = insert(reviews, parent.getId(), "批次如何核对？");
        reading.enqueue(trigger);
        var version = "a".repeat(64);
        var snapshot = new CommentReading.Snapshot(version, "验收", "批次按清单逐件核对。\n\n完成后登记。");
        when(article.snapshot(eq(42), anyString())).thenReturn(CommonResult.success(snapshot));
        when(agent.answer(anyString(), any())).thenReturn(
                CommonResult.success(new CommentReading.Answer("伪造出处", List.of(99), false)),
                CommonResult.success(new CommentReading.Answer("按清单逐件核对。", List.of(1), false)));
        reading.poll();
        assertThat(tasks.forArticle(42)).singleElement().satisfies(task -> {
            assertThat(task.commentId()).isEqualTo(trigger.getId());
            assertThat(task.status()).isEqualTo("FAILED");
        });
        assertThat(replyCount(jdbc, trigger.getId())).isZero();
        try {
            UserContext.setUser(UserInfo.builder().userId("9").build());
            assertThat(reading.retry(trigger.getId())).isFalse();
            UserContext.setUser(UserInfo.builder().userId("8").build());
            assertThat(transactions.execute(status -> reading.retry(trigger.getId())).booleanValue()).isTrue();
        } finally {
            UserContext.remove();
        }
        // Exercise lease recovery before a worker completes the retried task.
        assertThat(tasks.claim(trigger.getId(), "abandoned")).isEqualTo(1);
        jdbc.update("UPDATE review_reading_task SET lease_until = CURRENT_TIMESTAMP WHERE comment_id = ?", trigger.getId());
        reading.poll();
        reading.poll();
        assertThat(replyCount(jdbc, trigger.getId())).isEqualTo(1);
        assertThat(replyCount(jdbc, plain.getId())).isZero();
        var task = tasks.forArticle(42).get(0);
        var reply = reviews.selectById(task.replyId());
        assertThat(reply.getParentId()).isEqualTo(trigger.getId());
        assertThat(reply.getContent()).isEqualTo("按清单逐件核对。");
        assertThat(task.status()).isEqualTo("COMPLETED");
        var output = new ReviewListVO();
        output.setId(reply.getId());
        reading.annotate(42, List.of(output), List.of(reply));
        assertThat(output.getCitations()).containsExactly(new CommentReading.Evidence(1, "批次按清单逐件核对。"));
        verify(agent, times(2)).answer(anyString(), argThat(q ->
                q.question().equals(trigger.getContent()) && q.parentComment().equals(parent.getContent())));
        clearInvocations(agent);

        var stale = insert(reviews, parent.getId(), "同一个批次如何核对？");
        reading.enqueue(stale);
        var updated = new CommentReading.Snapshot("b".repeat(64), "验收", "更新后的公开内容。");
        when(article.snapshot(eq(42), anyString())).thenReturn(CommonResult.success(snapshot), CommonResult.success(updated));
        when(agent.answer(anyString(), any())).thenReturn(
                CommonResult.success(new CommentReading.Answer("旧版本的结果", List.of(1), false)));
        reading.poll();
        assertThat(replyCount(jdbc, stale.getId())).isZero();
        assertThat(tasks.forArticle(42)).anyMatch(item -> item.commentId() == stale.getId() && item.status().equals("FAILED"));

        var withdrawn = insert(reviews, parent.getId(), "下架时的提问");
        reading.enqueue(withdrawn);
        when(article.snapshot(eq(42), anyString())).thenReturn(CommonResult.success(snapshot), CommonResult.success());
        reading.poll();
        assertThat(replyCount(jdbc, withdrawn.getId())).isZero();
        assertThat(tasks.forArticle(42)).anyMatch(item -> item.commentId() == withdrawn.getId() && item.status().equals("CANCELLED"));

        when(article.snapshot(eq(42), anyString())).thenReturn(CommonResult.success(snapshot));
        var hidden = insert(reviews, parent.getId(), "另一条明确提问");
        reading.enqueue(hidden);
        when(agent.answer(anyString(), any())).thenAnswer(call -> {
            jdbc.update("UPDATE review SET status = 2 WHERE id = ?", root.getId());
            return CommonResult.success(new CommentReading.Answer("隐藏后不得发布", List.of(1), false));
        });
        reading.poll();
        assertThat(replyCount(jdbc, hidden.getId())).isZero();
        assertThat(tasks.forArticle(42)).anyMatch(item -> item.commentId() == hidden.getId() && item.status().equals("CANCELLED"));
    }

    private static int replyCount(JdbcTemplate jdbc, int trigger) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM review WHERE parent_id = ? AND user_id = -1", Integer.class, trigger);
    }

    private static ReviewDO insert(ReviewMapper reviews, int parent, String question) {
        var row = new ReviewDO();
        row.setTextId(42);
        row.setUserId(8);
        row.setParentId(parent);
        row.setContent(question);
        row.setStatus(0);
        reviews.insert(row);
        return row;
    }
}
