package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftRepairRunResult;
import com.putl.articleservice.api.dto.DraftVersionAdoptRequest;
import com.putl.articleservice.api.dto.FinishDraftRepairRequest;
import com.putl.articleservice.api.dto.StartDraftRepairRequest;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.ArticleDraftRepairRunMapper;
import com.putl.articleservice.mapper.ArticleDraftVersionMapper;
import com.putl.articleservice.service.DraftService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@EnabledIfEnvironmentVariable(named = "WRITING_REPAIR_MYSQL_URL", matches = ".+")
class DraftRepairMysqlTest {

    @Test
    void rollsBackAnIncompleteCommitAndReusesAConcurrentSuccessfulCommit() throws Exception {
        var datasource = new DriverManagerDataSource(System.getenv("WRITING_REPAIR_MYSQL_URL"),
                System.getenv("WRITING_REPAIR_MYSQL_USER"), System.getenv("WRITING_REPAIR_MYSQL_PASSWORD"));
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-draft-repair-run.sql"));
        migration.execute(datasource);
        migration.execute(datasource);
        var sql = new JdbcTemplate(datasource);
        var key = new GeneratedKeyHolder();
        sql.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO article_draft (user_id, title, content, current_version_no)
                    VALUES (7, '稿件', '原文字句', 2)
                    """, Statement.RETURN_GENERATED_KEYS);
            return statement;
        }, key);
        int draftId = key.getKey().intValue();
        String operation = UUID.randomUUID().toString();
        var start = new StartDraftRepairRequest(draftId, 2, operation, "{\"replacement\":\"新内容\"}");
        var candidate = new CreateDraftVersionRequest();
        candidate.setDraftId(draftId);
        candidate.setBaseVersionNo(2);
        candidate.setSourceType("OPTIMIZE");
        candidate.setTitle("稿件");
        candidate.setContent("新内容");
        var finish = new FinishDraftRepairRequest(draftId, operation, "{\"status\":\"VERIFIED\"}", candidate);

        try (var context = serviceContext(datasource)) {
            var service = context.getBean(DraftService.class);
            service.startDraftRepair(start);
            sql.execute("""
                    CREATE TRIGGER test_fail_repair_result BEFORE UPDATE ON article_draft_repair_run
                    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '模拟检查点保存失败'
                    """);
            try {
                assertThrows(DataAccessException.class, () -> service.finishDraftRepair(finish));
                assertEquals(0, candidateCount(sql, draftId));
            } finally {
                sql.execute("DROP TRIGGER test_fail_repair_result");
            }
        }

        try (var restarted = serviceContext(datasource)) {
            var service = restarted.getBean(DraftService.class);
            assertEquals(new DraftRepairRunResult(null, null), service.startDraftRepair(start));
            var gate = new CountDownLatch(1);
            var workers = Executors.newFixedThreadPool(2);
            try {
                var first = workers.submit(() -> {
                    gate.await();
                    return service.finishDraftRepair(finish);
                });
                var second = workers.submit(() -> {
                    gate.await();
                    return service.finishDraftRepair(finish);
                });
                gate.countDown();
                assertEquals(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
            } finally {
                workers.shutdownNow();
            }
            assertEquals(1, candidateCount(sql, draftId));
            var adopted = new DraftVersionAdoptRequest();
            adopted.setDraftId(draftId);
            adopted.setBaseVersionNo(2);
            adopted.setVersionNo(3);
            service.adoptVersion(adopted);
            assertEquals(new DraftRepairRunResult(finish.resultJson(), 3), service.startDraftRepair(start));
        }
    }

    private int candidateCount(JdbcTemplate sql, int draftId) {
        return sql.queryForObject("SELECT COUNT(*) FROM article_draft_version WHERE draft_id = ?", Integer.class, draftId);
    }

    private AnnotationConfigApplicationContext serviceContext(DriverManagerDataSource datasource) throws Exception {
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(datasource);
        factory.setConfiguration(new MybatisConfiguration());
        var sessions = factory.getObject();
        var configuration = sessions.getConfiguration();
        configuration.addMapper(ArticleDraftMapper.class);
        configuration.addMapper(ArticleDraftVersionMapper.class);
        configuration.addMapper(ArticleDraftRepairRunMapper.class);
        var template = new SqlSessionTemplate(sessions);
        var context = new AnnotationConfigApplicationContext();
        context.register(Transactions.class);
        context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(datasource));
        context.registerBean(DraftService.class, () -> new DraftServiceImpl(template.getMapper(ArticleDraftMapper.class),
                template.getMapper(ArticleDraftVersionMapper.class), template.getMapper(ArticleDraftRepairRunMapper.class)));
        context.refresh();
        return context;
    }

    @Configuration
    @EnableTransactionManagement
    static class Transactions {
    }
}
