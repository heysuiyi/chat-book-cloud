package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.FirstDraftTask;
import com.putl.agentservice.mapper.FirstDraftSectionMapper;
import com.putl.agentservice.mapper.FirstDraftSectionMapper.Key;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.WritingPlan;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "WRITING_CHECKPOINT_MYSQL_URL", matches = ".+")
class FirstDraftCheckpointMysqlTest {

    @Test
    void replaysCompletedSectionFromASeparateWorkerAfterInterruption() throws Exception {
        var original = migratedMapper();
        int sessionId = ThreadLocalRandom.current().nextInt(100_000, Integer.MAX_VALUE);
        int planVersion = 3;
        var plan = new WritingPlan("队列指南", "开发者", List.of("投递", "重试"), null, null, null);
        var firstTask = mock(FirstDraftTask.class);
        var summaryTask = mock(ArticleSummaryTask.class);
        var firstEngine = mock(ModelTaskExecutor.class);
        var first = new ArticleDraftResult("投递", "按序投递", "🧪 按序提交。");
        when(firstEngine.execute(eq(firstTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(first, 1, 1, 1, "fixture"))
                .thenThrow(new IllegalStateException("第二节中断"));
        var failed = new SectionalFirstDraft(firstEngine, firstTask, summaryTask, original);
        assertThrows(IllegalStateException.class, () ->
                failed.generate(sessionId, planVersion, plan, StreamingControl.noop(), null, null));
        var firstKey = new Key(sessionId, planVersion, SectionalFirstDraft.RULE_VERSION, 1);
        assertEquals(first, original.find(firstKey));
        assertNull(original.find(new Key(sessionId, planVersion, SectionalFirstDraft.RULE_VERSION, 2)));

        var restartedMapper = mapper(dataSource());
        var resumedEngine = mock(ModelTaskExecutor.class);
        when(resumedEngine.execute(eq(firstTask), any(ModelTaskContext.class), isNull(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(1);
            assertEquals(2, context.getFirstDraftSection().position());
            assertEquals("按序投递", context.getFirstDraftSection().previousSummary());
            return new AiInvocationResult<>(new ArticleDraftResult("重试", null, "重试保留事件 ID。"), 1, 1, 1, "fixture");
        });
        when(resumedEngine.execute(eq(summaryTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("投递与重试"), 1, 1, 1, "fixture"));
        var resumed = new SectionalFirstDraft(resumedEngine, firstTask, summaryTask, restartedMapper);
        var progress = new ArrayList<SectionalFirstDraft.SectionProgress>();
        var preview = new StringBuilder();
        var result = resumed.generate(sessionId, planVersion, plan, StreamingControl.noop(), progress::add, preview::append);

        assertEquals(List.of(true, false), progress.stream().map(SectionalFirstDraft.SectionProgress::reused).toList());
        assertEquals("## 投递\n\n🧪 按序提交。\n\n## 重试\n\n重试保留事件 ID。", result.getData().getContent());
        assertEquals(result.getData(), JsonUtil.getObjectMapper().readValue(preview.toString(), ArticleDraftResult.class));
        assertEquals(2, result.getTokenInput());
        assertNull(restartedMapper.find(new Key(sessionId, planVersion + 1, SectionalFirstDraft.RULE_VERSION, 1)));
        assertNull(restartedMapper.find(new Key(sessionId, planVersion, "sectional-v2", 1)));
    }

    @Test
    void concurrentWorkersReadTheSameImmutableWinner() throws Exception {
        var first = migratedMapper();
        var second = mapper(dataSource());
        var key = new Key(ThreadLocalRandom.current().nextInt(100_000, Integer.MAX_VALUE), 1, SectionalFirstDraft.RULE_VERSION, 1);
        var one = new ArticleDraftResult("候选一", "一", "第一份正文");
        var two = new ArticleDraftResult("候选二", "二", "第二份正文");
        var start = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var left = workers.submit(() -> {
                start.await();
                first.saveIfAbsent(key, one);
                return first.find(key);
            });
            var right = workers.submit(() -> {
                start.await();
                second.saveIfAbsent(key, two);
                return second.find(key);
            });
            start.countDown();
            var winner = left.get(15, TimeUnit.SECONDS);
            assertTrue(List.of(one, two).contains(winner));
            assertEquals(winner, right.get(15, TimeUnit.SECONDS));
        } finally {
            workers.shutdownNow();
        }
    }

    private FirstDraftSectionMapper migratedMapper() {
        var datasource = dataSource();
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-first-draft-section.sql"));
        migration.execute(datasource);
        migration.execute(datasource);
        return mapper(datasource);
    }

    private FirstDraftSectionMapper mapper(DriverManagerDataSource datasource) {
        var configuration = new Configuration(new Environment("checkpoint-test", new SpringManagedTransactionFactory(), datasource));
        configuration.addMapper(FirstDraftSectionMapper.class);
        return new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration)).getMapper(FirstDraftSectionMapper.class);
    }

    private DriverManagerDataSource dataSource() {
        return new DriverManagerDataSource(System.getenv("WRITING_CHECKPOINT_MYSQL_URL"),
                System.getenv("WRITING_CHECKPOINT_MYSQL_USER"), System.getenv("WRITING_CHECKPOINT_MYSQL_PASSWORD"));
    }
}
