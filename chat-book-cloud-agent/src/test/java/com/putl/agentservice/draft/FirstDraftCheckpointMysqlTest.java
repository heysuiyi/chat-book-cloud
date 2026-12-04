package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.FirstDraftSectionReviewTask;
import com.putl.agentservice.client.task.FirstDraftSectionReviewTask.Assessment;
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
        var reviewTask = mock(FirstDraftSectionReviewTask.class);
        allowSections(firstEngine, reviewTask);
        var first = new ArticleDraftResult("投递", "按序投递", "🧪 按序提交。");
        when(firstEngine.execute(eq(firstTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(first, 1, 1, 1, "fixture"))
                .thenThrow(new IllegalStateException("第二节中断"));
        var failed = new SectionalFirstDraft(firstEngine, firstTask, reviewTask, summaryTask, original);
        assertThrows(IllegalStateException.class, () ->
                failed.generate(sessionId, planVersion, plan, StreamingControl.noop(), null, null));
        var firstKey = new Key(sessionId, planVersion, SectionalFirstDraft.RULE_VERSION, 1);
        assertEquals(first, original.find(firstKey));
        assertNull(original.find(new Key(sessionId, planVersion, SectionalFirstDraft.RULE_VERSION, 2)));

        var restartedMapper = mapper(dataSource());
        var resumedEngine = mock(ModelTaskExecutor.class);
        allowSections(resumedEngine, reviewTask);
        when(resumedEngine.execute(eq(firstTask), any(ModelTaskContext.class), isNull(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(1);
            assertEquals(2, context.getFirstDraftSection().position());
            assertEquals("按序投递", context.getFirstDraftSection().previousSummary());
            return new AiInvocationResult<>(new ArticleDraftResult("重试", null, "重试保留事件 ID。"), 1, 1, 1, "fixture");
        });
        when(resumedEngine.execute(eq(summaryTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("投递与重试"), 1, 1, 1, "fixture"));
        var resumed = new SectionalFirstDraft(resumedEngine, firstTask, reviewTask, summaryTask, restartedMapper);
        var progress = new ArrayList<SectionalFirstDraft.SectionProgress>();
        var preview = new StringBuilder();
        var result = resumed.generate(sessionId, planVersion, plan, StreamingControl.noop(), progress::add, preview::append);

        assertEquals(List.of(true, false), progress.stream().map(SectionalFirstDraft.SectionProgress::reused).toList());
        assertEquals("## 投递\n\n🧪 按序提交。\n\n## 重试\n\n重试保留事件 ID。", result.getData().getContent());
        assertEquals(result.getData(), JsonUtil.getObjectMapper().readValue(preview.toString(), ArticleDraftResult.class));
        assertEquals(2, result.getTokenInput());
        assertNull(restartedMapper.find(new Key(sessionId, planVersion + 1, SectionalFirstDraft.RULE_VERSION, 1)));
        assertNull(restartedMapper.find(new Key(sessionId, planVersion, SectionalFirstDraft.LEGACY_RULE_VERSION, 1)));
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

    @Test
    void promotesAValidLegacyPrefixAndRebuildsSectionsAfterTheFirstDivergence() {
        var checkpoints = migratedMapper();
        int sessionId = ThreadLocalRandom.current().nextInt(100_000, Integer.MAX_VALUE);
        int version = 7;
        var first = new ArticleDraftResult("已核验的旧首节", "首节摘要", "旧首节的正文。");
        var second = new ArticleDraftResult("需要返修的旧节", "旧摘要", "二级标题\n----");
        var third = new ArticleDraftResult("依赖旧摘要的末节", "旧末节摘要", "过期正文。");
        checkpoints.saveIfAbsent(new Key(sessionId, version, SectionalFirstDraft.LEGACY_RULE_VERSION, 1), first);
        checkpoints.saveIfAbsent(new Key(sessionId, version, SectionalFirstDraft.LEGACY_RULE_VERSION, 2), second);
        checkpoints.saveIfAbsent(new Key(sessionId, version, SectionalFirstDraft.LEGACY_RULE_VERSION, 3), third);
        var plan = new WritingPlan("旧计划", "", List.of("首节", "次节", "末节"), null, null, null);
        var draftTask = mock(FirstDraftTask.class);
        var summaryTask = mock(ArticleSummaryTask.class);
        var engine = mock(ModelTaskExecutor.class);
        var reviewTask = mock(FirstDraftSectionReviewTask.class);
        allowSections(engine, reviewTask);
        var regenerated = new ArrayList<Integer>();
        when(engine.execute(eq(draftTask), any(ModelTaskContext.class), isNull(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(1);
            var section = context.getFirstDraftSection();
            regenerated.add(section.position());
            if (section.position() == 2) {
                assertEquals(first.getSummary(), section.previousSummary());
                return new AiInvocationResult<>(new ArticleDraftResult("新次节", "新摘要", "新次节正文。"), 1, 1, 1, "fixture");
            }
            assertEquals("新摘要", section.previousSummary());
            return new AiInvocationResult<>(new ArticleDraftResult("新末节", "", "新末节正文。"), 1, 1, 1, "fixture");
        });
        when(engine.execute(eq(summaryTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new ArticleSummaryResponse("新合稿摘要"), 1, 1, 1, "fixture"));
        var runner = new SectionalFirstDraft(engine, draftTask, reviewTask, summaryTask, checkpoints);

        var result = runner.generate(sessionId, version, plan, StreamingControl.noop(), null, null);

        assertEquals(List.of(2, 3), regenerated);
        assertEquals(first, checkpoints.find(new Key(sessionId, version, SectionalFirstDraft.RULE_VERSION, 1)));
        assertEquals(second, checkpoints.find(new Key(sessionId, version, SectionalFirstDraft.LEGACY_RULE_VERSION, 2)));
        assertEquals("## 已核验的旧首节\n\n旧首节的正文。\n\n## 新次节\n\n新次节正文。\n\n## 新末节\n\n新末节正文。",
                result.getData().getContent());
    }

    private void allowSections(ModelTaskExecutor engine, FirstDraftSectionReviewTask reviewTask) {
        when(engine.execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(new Assessment(List.of()), 0, 0, 0, "fixture"));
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
