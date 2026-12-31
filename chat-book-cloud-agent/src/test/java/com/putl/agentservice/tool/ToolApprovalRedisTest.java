package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.api.http.ToolApprovalController;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.config.ModelDispatchProperties;
import com.putl.agentservice.draft.DraftRevisionService;
import com.putl.agentservice.draft.ProjectCandidateConfirmation;
import com.putl.agentservice.mapper.PlanDocuments;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.tool.ToolApprovalService.Status;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand.Action;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.putl.agentservice.workspace.ProjectInputs;
import com.putl.agentservice.workspace.WritingPermissions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "AGENT_TEST_REDIS_PORT", matches = "[0-9]+")
class ToolApprovalRedisTest {
    private static final String USER = "8";
    private static final int SESSION = 12;

    private LettuceConnectionFactory firstConnection;
    private LettuceConnectionFactory secondConnection;
    private StringRedisTemplate redis;
    private ToolApprovalService first;
    private ToolApprovalService second;
    private DistributedRunCancellation firstStop;
    private DistributedRunCancellation secondStop;
    private String approvalId;
    private String key;

    @BeforeEach
    void openTwoClients() {
        int port = Integer.parseInt(System.getenv("AGENT_TEST_REDIS_PORT"));
        firstConnection = connect(port);
        secondConnection = connect(port);
        redis = new StringRedisTemplate(firstConnection);
        var otherRedis = new StringRedisTemplate(secondConnection);
        var properties = new ModelDispatchProperties();
        properties.setRedisScope("tool-approval-test-" + UUID.randomUUID());
        properties.setCapacityPollMs(25);
        firstStop = new DistributedRunCancellation(redis, properties);
        secondStop = new DistributedRunCancellation(otherRedis, properties);
        first = new ToolApprovalService(redis, firstStop);
        second = new ToolApprovalService(otherRedis, secondStop);
    }

    private void createApproval(String tool, JsonNode arguments) {
        approvalId = first.request(USER, tool, SESSION, 4, arguments);
        key = "chatbook:tool-approval:v1:" + USER + ":" + approvalId;
    }

    @Test
    void accountModeAndMessageInputsAreIndependentOfApprovalRecordsAndIsolatedAcrossInstances() {
        var user = UUID.randomUUID().toString();
        key = "chatbook:writing-permissions:v1:" + user;
        var other = new StringRedisTemplate(secondConnection);
        var mode = new WritingPermissions(redis);
        mode.select(user, "full-access");
        assertEquals("full-access", new WritingPermissions(other).current(user));
        assertEquals(-1L, redis.getExpire(key));
        var inputs = new ProjectInputs(redis);
        var files = List.of(new com.putl.agentservice.model.dto.ProjectFile("notes.md", "测试内容"));
        var id = inputs.stage(user, SESSION, files);
        assertThrows(IllegalArgumentException.class, () -> inputs.take(USER, SESSION, id));
        assertThrows(IllegalArgumentException.class, () -> inputs.take(user, SESSION + 1, id));
        assertEquals(files, new ProjectInputs(other).take(user, SESSION, id));
        assertThrows(IllegalArgumentException.class, () -> inputs.take(user, SESSION, id));
        var request = UUID.randomUUID().toString();
        String operationId = new ToolReceipts(redis).claim(user, SESSION, request);
        try {
            assertThrows(IllegalStateException.class, () -> new ToolReceipts(other).claim(user, SESSION, request));
            assertThrows(IllegalArgumentException.class, () -> first.read(user, SESSION, operationId));
        } finally {
            redis.delete("chatbook:direct-tool:v1:" + user + ":" + SESSION + ":" + request);
        }
    }

    @AfterEach
    void closeClientsAndRemoveOnlyTheTestApproval() {
        try {
            if (key != null) redis.delete(key);
        } finally {
            if (firstStop != null) firstStop.close();
            if (secondStop != null) secondStop.close();
            if (firstConnection != null) firstConnection.destroy();
            if (secondConnection != null) secondConnection.destroy();
        }
    }

    @Test
    void oneClientExecutesAndBothCanReplayTheReceiptWithoutExtendingTheTtl() throws Exception {
        createApproval(WritingTool.REVISE_DRAFT.id(), null);
        long initialTtl = redis.getExpire(key, TimeUnit.SECONDS);
        assertTrue(initialTtl > 0 && initialTtl <= Duration.ofMinutes(30).toSeconds());
        assertTrue(redis.expire(key, Duration.ofMinutes(1)));
        first.decide(USER, SESSION, approvalId, true);
        var calls = new AtomicInteger();
        var callersReady = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var releaseAction = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        var outcomes = new ExecutorCompletionService<JsonNode>(workers);
        try {
            for (var client : List.of(first, second)) {
                outcomes.submit(() -> {
                    callersReady.countDown();
                    await(start);
                    return client.executeOnce(USER, SESSION, approvalId, approval -> {
                        calls.incrementAndGet();
                        await(releaseAction);
                        return Map.of("version", 5);
                    });
                });
            }

            await(callersReady);
            start.countDown();
            // Keep the winning action in flight until the competing call has returned.
            var rejected = outcomes.poll(5, TimeUnit.SECONDS);
            assertNotNull(rejected, "The competing caller should return while the action is running");
            var error = assertThrows(ExecutionException.class, rejected::get);
            assertInstanceOf(IllegalArgumentException.class, error.getCause());
            assertEquals(Status.RUNNING, second.read(USER, SESSION, approvalId).status());
            assertFalse(second.stopRepair(USER, SESSION, approvalId));
            assertThrows(IllegalArgumentException.class, () -> second.recoverRunningReceipt(USER, SESSION, approvalId,
                    approval -> { throw new AssertionError("Recovery requires a supported tool"); }));
            releaseAction.countDown();

            var completed = outcomes.poll(5, TimeUnit.SECONDS);
            assertNotNull(completed, "The winning caller should publish a receipt");
            var result = completed.get().path("version").asInt();
            assertEquals(5, result);
            for (var client : List.of(first, second)) {
                var replay = client.executeOnce(USER, SESSION, approvalId,
                        approval -> { throw new AssertionError("A completed approval cannot execute again"); });
                assertEquals(result, replay.path("version").asInt());
            }
            assertEquals(1, calls.get());
            long finalTtl = redis.getExpire(key, TimeUnit.SECONDS);
            assertTrue(finalTtl > 0 && finalTtl <= Duration.ofMinutes(1).toSeconds());
        } finally {
            start.countDown();
            releaseAction.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void aLateReceiptCannotRecreateAnApprovalThatExpiredDuringExecution() {
        createApproval(WritingTool.REVISE_DRAFT.id(), null);
        first.decide(USER, SESSION, approvalId, true);

        var error = assertThrows(IllegalStateException.class, () -> first.executeOnce(USER, SESSION, approvalId, approval -> {
            assertTrue(redis.expire(key, Duration.ofMillis(100)));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (Boolean.TRUE.equals(redis.hasKey(key)) && System.nanoTime() < deadline) {
                try {
                    Thread.sleep(10);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                }
            }
            assertFalse(redis.hasKey(key));
            return Map.of("version", 5);
        }));

        assertTrue(error.getMessage().contains("回执暂未确认"));
        assertFalse(redis.hasKey(key));
        assertFalse(second.isAvailable(USER, SESSION, approvalId));
        assertThrows(IllegalArgumentException.class, () -> second.status(USER, SESSION, approvalId));
        assertThrows(IllegalArgumentException.class, () -> second.executeOnce(USER, SESSION, approvalId,
                approval -> { throw new AssertionError("An expired approval cannot execute again"); }));
    }

    @Test
    void publicationRetryResumesOnlyTheApprovedDraftVersion() {
        var plans = mock(WritingPlanService.class);
        var articles = mock(ArticleClient.class);
        var articleTools = new ArticleTools(articles);
        var workspace = new WorkspaceToolActions(plans, articles, mock(PlanTools.class),
                mock(DraftTools.class), articleTools);
        var tools = new ToolExecutor(second, plans, workspace,
                mock(ToolActivityUpdates.class));
        var session = AgentSessionDO.builder().id(SESSION).userId(8).targetDraftId(24).build();
        when(plans.requireOwnedSession(SESSION, USER)).thenReturn(session);
        var base = DraftDetailDTO.builder().draftId(24).articleId(42).userId(8).currentVersionNo(4).status("DRAFT").build();
        createApproval(WritingTool.PUBLISH_DRAFT.id(), JsonUtil.getObjectMapper()
                .valueToTree(ApprovalArguments.forDraft(1, base).build()));
        first.decide(USER, SESSION, approvalId, true);
        assertThrows(AssertionError.class, () -> first.executeOnce(USER, SESSION, approvalId,
                approval -> { throw new AssertionError("Worker stopped before submitting"); }));

        assertTrue(tools.status(USER, SESSION, approvalId).canCheckReceipt());
        verifyNoInteractions(articles);
        assertThrows(IllegalArgumentException.class,
                () -> tools.decide(USER, SESSION + 1, approvalId, true, false, null));
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(base));
        var command = new WorkspaceArticleCommand(42, 24, 8, 4, Action.PUBLISH, approvalId);
        when(articles.changeWorkspaceArticle(command)).thenReturn(CommonResult.success("PENDING_REVIEW"));
        var result = (JsonNode) tools.decide(USER, SESSION, approvalId, true, false, null);
        assertEquals("PENDING_REVIEW", result.path("modelResult").path("status").asText());
        assertEquals(result, tools.decide(USER, SESSION, approvalId, true, false, null));
        verify(articles).changeWorkspaceArticle(command);
        verify(articles, never()).findPublicationReceipt(42, 24, 8, 4, approvalId, Action.PUBLISH);
    }

    @Test
    void deletionRequiresBothConfirmationsAndAnotherInstanceCanRecoverItsReceipt() {
        var plans = mock(WritingPlanService.class);
        var articles = mock(ArticleClient.class);
        var articleTools = new ArticleTools(articles);
        var workspace = new WorkspaceToolActions(plans, articles, mock(PlanTools.class),
                mock(DraftTools.class), articleTools);
        var firstInstance = new ToolExecutor(first, plans, workspace, mock(ToolActivityUpdates.class));
        var secondInstance = new ToolExecutor(second, plans, workspace, mock(ToolActivityUpdates.class));
        var session = AgentSessionDO.builder().id(SESSION).userId(8).targetDraftId(24).build();
        when(plans.requireOwnedSession(SESSION, USER)).thenReturn(session);
        var base = DraftDetailDTO.builder().draftId(24).articleId(42).userId(8).currentVersionNo(4).build();
        createApproval(WritingTool.DELETE_DRAFT.id(), JsonUtil.getObjectMapper()
                .valueToTree(ApprovalArguments.forDraft(1, base).build()));

        assertThrows(IllegalArgumentException.class,
                () -> firstInstance.decide(USER, SESSION, approvalId, true, true, null));
        assertEquals(Map.of("requiresSecondConfirmation", true),
                firstInstance.decide(USER, SESSION, approvalId, true, false, null));
        assertEquals(Map.of("requiresSecondConfirmation", true),
                secondInstance.decide(USER, SESSION, approvalId, true, false, null));
        verifyNoInteractions(articles);

        var command = new WorkspaceArticleCommand(42, 24, 8, 4, Action.DELETE_DRAFT, approvalId);
        when(articles.changeWorkspaceArticle(command)).thenThrow(new AssertionError("Worker exited after submission"));
        assertThrows(AssertionError.class, () -> firstInstance.decide(USER, SESSION, approvalId, true, true, null));
        assertTrue(secondInstance.status(USER, SESSION, approvalId).canCheckReceipt());

        session.setTargetDraftId(25);
        assertThrows(IllegalArgumentException.class,
                () -> secondInstance.decide(USER, SESSION, approvalId, true, true, null));
        session.setTargetDraftId(24);
        when(articles.findPublicationReceipt(42, 24, 8, 4, approvalId, Action.DELETE_DRAFT))
                .thenReturn(CommonResult.success(null), CommonResult.success("DELETED"));
        assertThrows(IllegalArgumentException.class,
                () -> secondInstance.decide(USER, SESSION, approvalId, true, true, null));
        assertEquals(Status.RUNNING, secondInstance.status(USER, SESSION, approvalId).status());
        var result = (JsonNode) secondInstance.decide(USER, SESSION, approvalId, true, true, null);
        assertEquals("DELETED", result.path("modelResult").path("status").asText());
        assertEquals(result, firstInstance.decide(USER, SESSION, approvalId, true, true, null));
        verify(articles).changeWorkspaceArticle(command);
        verify(articles, never()).getDraftDetail(24);
    }

    @Test
    void anotherInstanceInspectsAndRecoversAnInterruptedPreciseEditThroughTheApprovalEntryPoint() throws Exception {
        var plans = mock(WritingPlanService.class);
        var articles = mock(ArticleClient.class);
        var drafts = mock(DraftRevisionService.class);
        var planTools = new PlanTools(mock(PlanDocumentService.class));
        var articleTools = new ArticleTools(articles);
        var workspace = new WorkspaceToolActions(plans, articles, planTools,
                new DraftTools(drafts, mock(ProjectCandidateConfirmation.class), second, planTools, new ToolReceipts(redis)),
                articleTools);
        var retryingInstance = new ToolExecutor(second, plans, workspace, mock(ToolActivityUpdates.class));
        when(plans.requireOwnedSession(SESSION, USER)).thenReturn(
                AgentSessionDO.builder().id(SESSION).userId(8).targetDraftId(24).build());
        var base = DraftDetailDTO.builder().draftId(24).articleId(42).userId(8).currentVersionNo(4).build();
        createApproval(WritingTool.PRECISE_EDIT_DRAFT.id(), JsonUtil.getObjectMapper()
                .valueToTree(ApprovalArguments.forDraft(1, base).build()));
        assertEquals(Status.PENDING, retryingInstance.status(USER, SESSION, approvalId).status());
        first.decide(USER, SESSION, approvalId, true);
        // Exit the action before its receipt is written, leaving Redis in RUNNING.
        assertThrows(AssertionError.class, () -> first.executeOnce(USER, SESSION, approvalId,
                approval -> { throw new AssertionError("Worker stopped before publishing the receipt"); }));
        assertEquals(Status.RUNNING, second.read(USER, SESSION, approvalId).status());
        var saved = redis.opsForValue().get(key);
        var mvc = MockMvcBuilders.standaloneSetup(new ToolApprovalController(retryingInstance)).build();
        UserContext.setUser(UserInfo.builder().userId(USER).build());
        try {
            mvc.perform(get("/agent/tools/status").param("sessionId", Integer.toString(SESSION)).param("approvalId", approvalId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("RUNNING"))
                    .andExpect(jsonPath("$.data.canRequestStop").value(false))
                    .andExpect(jsonPath("$.data.canCheckReceipt").value(true))
                    .andExpect(jsonPath("$.data.arguments").doesNotExist())
                    .andExpect(jsonPath("$.data.result").doesNotExist());
        } finally {
            UserContext.remove();
        }
        assertEquals(saved, redis.opsForValue().get(key));
        assertThrows(IllegalArgumentException.class, () -> retryingInstance.status(USER, SESSION + 1, approvalId));
        assertThrows(IllegalArgumentException.class, () -> retryingInstance.status("9", SESSION, approvalId));
        verifyNoInteractions(articles, drafts);

        var current = DraftDetailDTO.builder().draftId(24).articleId(42).userId(8).currentVersionNo(5)
                .status("DRAFT").title("标题").content("新正文").build();
        when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(current));
        when(articles.matchesCurrentConfirmation(24, 8, 4, 5, approvalId))
                .thenReturn(CommonResult.success(false), CommonResult.success(true));

        assertThrows(IllegalArgumentException.class,
                () -> retryingInstance.decide(USER, SESSION + 1, approvalId, true, false, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> retryingInstance.decide(USER, SESSION, approvalId, true, false, List.of()));
        assertEquals(Status.RUNNING, second.read(USER, SESSION, approvalId).status());

        var receipt = (JsonNode) retryingInstance.decide(USER, SESSION, approvalId, true, false, List.of());
        assertEquals(5, receipt.path("modelResult").path("candidateVersionNo").asInt());
        assertEquals("新正文", receipt.path("modelResult").path("content").asText());
        assertEquals(receipt, retryingInstance.decide(USER, SESSION, approvalId, true, false, List.of()));
        assertEquals(Status.COMPLETED, second.read(USER, SESSION, approvalId).status());
        var completed = retryingInstance.status(USER, SESSION, approvalId);
        assertEquals(Status.COMPLETED, completed.status());
        assertFalse(completed.canCheckReceipt());
        verifyNoInteractions(drafts);
    }

    @ParameterizedTest
    @CsvSource({
            "read_article_draft, 4",
            "read_article_draft, 5",
            "read_writing_plan, 4",
            "read_writing_plan, 5"
    })
    void interruptedReadCanOnlyRecoverTheApprovedVersion(String tool, int currentVersion) {
        var plans = mock(WritingPlanService.class);
        var documents = mock(PlanDocumentService.class);
        var articles = mock(ArticleClient.class);
        var drafts = mock(DraftRevisionService.class);
        var planTools = new PlanTools(documents);
        var articleTools = new ArticleTools(articles);
        var workspace = new WorkspaceToolActions(plans, articles, planTools,
                new DraftTools(drafts, mock(ProjectCandidateConfirmation.class), second, planTools, new ToolReceipts(redis)),
                articleTools);
        var tools = new ToolExecutor(second, plans, workspace, mock(ToolActivityUpdates.class));
        when(plans.requireOwnedSession(SESSION, USER)).thenReturn(
                AgentSessionDO.builder().id(SESSION).userId(8).targetDraftId(24).build());
        boolean readsPlan = WritingTool.READ_WRITING_PLAN.matches(tool);
        var draft = DraftDetailDTO.builder().draftId(24).articleId(42).userId(8).currentVersionNo(4).build();
        var args = readsPlan ? ApprovalArguments.forPlan(4, null)
                : ApprovalArguments.forDraft(0, draft).build();
        createApproval(tool, JsonUtil.getObjectMapper().valueToTree(args));
        first.decide(USER, SESSION, approvalId, true);
        assertThrows(AssertionError.class, () -> first.executeOnce(USER, SESSION, approvalId,
                approval -> { throw new AssertionError("Worker stopped before the read receipt was written"); }));
        assertTrue(tools.status(USER, SESSION, approvalId).canCheckReceipt());
        var saved = redis.opsForValue().get(key);

        if (readsPlan) {
            when(documents.currentInSession(SESSION, USER)).thenReturn(new PlanDocumentService.SessionPlan(
                    new PlanDocumentService.Document(currentVersion, "# 计划"), true));
        } else {
            draft.setCurrentVersionNo(currentVersion);
            draft.setStatus("DRAFT");
            draft.setContent("已保存正文");
            when(articles.getDraftDetail(24)).thenReturn(CommonResult.success(draft));
        }

        if (currentVersion == 4) {
            var receipt = (JsonNode) tools.decide(USER, SESSION, approvalId, true, false, List.of());
            assertEquals(readsPlan ? "# 计划" : "已保存正文",
                    receipt.path("modelResult").path(readsPlan ? "markdown" : "content").asText());
            assertEquals(receipt, tools.decide(USER, SESSION, approvalId, true, false, List.of()));
            assertEquals(Status.COMPLETED, tools.status(USER, SESSION, approvalId).status());
        } else {
            assertThrows(IllegalArgumentException.class, () -> tools.decide(USER, SESSION, approvalId, true, false, List.of()));
            assertEquals(saved, redis.opsForValue().get(key));
        }
        if (readsPlan) {
            verify(documents).currentInSession(SESSION, USER);
            verifyNoInteractions(articles);
        } else {
            verify(articles).getDraftDetail(24);
            verifyNoInteractions(documents);
        }
        verifyNoInteractions(drafts);
    }

    @Test
    void aDelayedRecoveryCannotPublishAReceiptForTheNextExecution() throws Exception {
        createApproval(WritingTool.PRECISE_EDIT_DRAFT.id(), null);
        first.decide(USER, SESSION, approvalId, true);
        var originalEntered = new CountDownLatch(1);
        var failOriginal = new CountDownLatch(1);
        var retryEntered = new CountDownLatch(1);
        var finishRetry = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var original = workers.submit(() -> first.executeOnce(USER, SESSION, approvalId, approval -> {
                originalEntered.countDown();
                await(failOriginal);
                throw new IllegalStateException("Original execution failed");
            }));
            await(originalEntered);
            var retry = workers.submit(() -> {
                assertThrows(ExecutionException.class, () -> original.get(5, TimeUnit.SECONDS));
                return first.executeOnce(USER, SESSION, approvalId, approval -> {
                    retryEntered.countDown();
                    await(finishRetry);
                    return Map.of("version", 6);
                });
            });

            assertThrows(IllegalStateException.class, () -> second.recoverRunningReceipt(USER, SESSION, approvalId, approval -> {
                failOriginal.countDown();
                await(retryEntered);
                return Map.of("version", 5);
            }));
            assertEquals(Status.RUNNING, second.read(USER, SESSION, approvalId).status());
            finishRetry.countDown();

            var receipt = retry.get(5, TimeUnit.SECONDS);
            assertEquals(6, receipt.path("version").asInt());
            assertEquals(receipt, second.read(USER, SESSION, approvalId).result());
        } finally {
            failOriginal.countDown();
            finishRetry.countDown();
            workers.shutdownNow();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reviewReceiptRecoveryUsesTheFrozenArchiveDecision(boolean archiveForBook) {
        var arguments = JsonUtil.getObjectMapper().createObjectNode();
        arguments.putObject("review").put("archiveForBook", archiveForBook);
        createApproval(WritingTool.REVIEW_DRAFT.id(), arguments);
        first.decide(USER, SESSION, approvalId, true);
        assertThrows(AssertionError.class, () -> first.executeOnce(USER, SESSION, approvalId,
                approval -> { throw new AssertionError("Worker exited before the review receipt was written"); }));

        var workspace = mock(WorkspaceToolActions.class);
        var tools = new ToolExecutor(second,
                mock(WritingPlanService.class), workspace, mock(ToolActivityUpdates.class));
        assertEquals(archiveForBook, tools.status(USER, SESSION, approvalId).canCheckReceipt());
        if (archiveForBook) {
            var args = JsonUtil.getObjectMapper().convertValue(arguments, ApprovalArguments.class);
            when(workspace.recoverReceipt(WritingTool.REVIEW_DRAFT.id(), USER, SESSION, args, approvalId))
                    .thenReturn(new WorkspaceToolActions.Result(Map.of("archiveId", "archive-24"), null));
            var receipt = (JsonNode) tools.decide(USER, SESSION, approvalId, true, false, List.of());
            assertEquals("archive-24", receipt.path("modelResult").path("archiveId").asText());
        } else {
            assertThrows(IllegalArgumentException.class,
                    () -> tools.decide(USER, SESSION, approvalId, true, false, List.of()));
            verifyNoInteractions(workspace);
        }
    }

    @Test
    void originalCallerReadsTheReceiptWhenAnotherInstanceAlreadyRecoveredIt() {
        createApproval(WritingTool.PRECISE_EDIT_DRAFT.id(), null);
        first.decide(USER, SESSION, approvalId, true);
        var receipt = first.executeOnce(USER, SESSION, approvalId, approval -> {
            var recovered = second.recoverRunningReceipt(USER, SESSION, approvalId, saved -> Map.of("version", 5));
            assertEquals(5, recovered.path("version").asInt());
            return Map.of("version", 5);
        });
        assertEquals(receipt, second.read(USER, SESSION, approvalId).result());
        redis.expire(key, Duration.ZERO);
        assertThrows(IllegalArgumentException.class, () -> second.recoverRunningReceipt(USER, SESSION, approvalId,
                approval -> { throw new AssertionError("Expired approvals cannot be recovered"); }));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @EnabledIfEnvironmentVariable(named = "WRITING_CHECKPOINT_MYSQL_URL", matches = ".+")
    void planApprovalRecoveryResumesMissingWritesAndReturnsHistoricalReceipts(boolean originalCommitted) throws Exception {
        var datasource = new DriverManagerDataSource(System.getenv("WRITING_CHECKPOINT_MYSQL_URL"),
                System.getenv("WRITING_CHECKPOINT_MYSQL_USER"), System.getenv("WRITING_CHECKPOINT_MYSQL_PASSWORD"));
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migrate-agent-plan-document.sql"));
        migration.execute(datasource);
        migration.execute(datasource);
        var sql = new JdbcTemplate(datasource);
        int sessionId = ThreadLocalRandom.current().nextInt(100_000, Integer.MAX_VALUE);
        sql.update("INSERT INTO agent_session(id, user_id, scene_type) VALUES (?, ?, 'DRAFT')", sessionId, 8);
        var plans = mock(WritingPlanService.class);
        when(plans.requireOwnedSession(sessionId, USER)).thenReturn(
                AgentSessionDO.builder().id(sessionId).userId(8).build());
        try (var context = new AnnotationConfigApplicationContext()) {
            var config = new Configuration(new Environment("plan-approval-test", new SpringManagedTransactionFactory(), datasource));
            config.addMapper(PlanDocuments.class);
            var template = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config));
            var transactions = new DataSourceTransactionManager(datasource);
            context.register(PlanTransactions.class);
            context.registerBean(DataSourceTransactionManager.class, () -> transactions);
            context.registerBean(PlanDocumentService.class, () -> new PlanDocumentService(plans, template.getMapper(PlanDocuments.class)));
            context.refresh();
            var documents = context.getBean(PlanDocumentService.class);

            var articles = mock(ArticleClient.class);
            var drafts = mock(DraftRevisionService.class);
            var planTools = new PlanTools(documents);
            var articleTools = new ArticleTools(articles);
            var workspace = spy(new WorkspaceToolActions(plans, articles, planTools,
                    new DraftTools(drafts, mock(ProjectCandidateConfirmation.class), second, planTools, new ToolReceipts(redis)),
                    articleTools));
            var retryingInstance = new ToolExecutor(second, plans, workspace, mock(ToolActivityUpdates.class));

            String initial = "# 原计划";
            String createApprovalId = UUID.randomUUID().toString();
            var created = documents.save(sessionId, USER, 0, initial, createApprovalId);
            assertEquals(created, documents.save(sessionId, USER, 0, initial, createApprovalId));
            assertThrows(IllegalArgumentException.class,
                    () -> documents.save(sessionId, USER, 1, initial, createApprovalId));
            assertThrows(IllegalArgumentException.class,
                    () -> documents.save(sessionId, USER, 0, "# 另一份计划", createApprovalId));

            String markdown = originalCommitted ? initial : "# 续做后的计划";
            var args = ApprovalArguments.forPlan(1, markdown);
            var tool = WritingTool.UPDATE_WRITING_PLAN.id();
            approvalId = first.request(USER, tool, sessionId, 1, JsonUtil.getObjectMapper().valueToTree(args));
            key = "chatbook:tool-approval:v1:" + USER + ":" + approvalId;
            first.decide(USER, sessionId, approvalId, true);

            var interruption = new AssertionError("Worker stopped before recording the Redis receipt");
            assertSame(interruption, assertThrows(AssertionError.class, () -> first.executeOnce(USER, sessionId, approvalId, approval -> {
                if (originalCommitted) {
                    workspace.execute(tool, USER, sessionId, args, null, approvalId);
                } else {
                    new TransactionTemplate(transactions).executeWithoutResult(status -> {
                        documents.save(sessionId, USER, 1, markdown, approvalId);
                        status.setRollbackOnly();
                    });
                }
                throw interruption;
            })));
            assertEquals(Status.RUNNING, second.read(USER, sessionId, approvalId).status());
            assertEquals(1, documents.current(sessionId, USER).version());

            JsonNode receipt;
            if (originalCommitted) {
                documents.save(sessionId, USER, 1, "# 新版计划", UUID.randomUUID().toString());
                assertThrows(IllegalArgumentException.class,
                        () -> documents.save(sessionId, USER, 1, markdown, UUID.randomUUID().toString()));
                sql.update("UPDATE agent_session SET target_draft_id = 24 WHERE id = ?", sessionId);
                assertThrows(IllegalArgumentException.class,
                        () -> documents.save(sessionId, USER, 2, markdown, UUID.randomUUID().toString()));
                receipt = (JsonNode) retryingInstance.decide(USER, sessionId, approvalId, true, false, List.of());
            } else {
                var originalInstance = new ToolExecutor(first,
                        plans, workspace, mock(ToolActivityUpdates.class));
                var workers = Executors.newFixedThreadPool(2);
                var bothRecovering = new CountDownLatch(2);
                doAnswer(call -> {
                    bothRecovering.countDown();
                    await(bothRecovering);
                    return call.callRealMethod();
                }).when(workspace).recoverReceipt(tool, USER, sessionId, args, approvalId);
                try {
                    var left = workers.submit(() ->
                            originalInstance.decide(USER, sessionId, approvalId, true, false, List.of()));
                    var right = workers.submit(() ->
                            retryingInstance.decide(USER, sessionId, approvalId, true, false, List.of()));
                    receipt = (JsonNode) left.get(10, TimeUnit.SECONDS);
                    assertEquals(receipt, right.get(10, TimeUnit.SECONDS));
                } finally {
                    workers.shutdownNow();
                }
            }
            assertEquals(originalCommitted ? 1 : 2, receipt.path("modelResult").path("version").asInt());
            assertEquals(markdown, receipt.path("modelResult").path("markdown").asText());
            assertEquals(2, documents.current(sessionId, USER).version());
            assertEquals(1, sql.queryForObject(
                    "SELECT COUNT(*) FROM agent_plan_approval WHERE session_id = ? AND approval_id = ?",
                    Integer.class, sessionId, approvalId));
            assertEquals(receipt, retryingInstance.decide(USER, sessionId, approvalId, true, false, List.of()));
            verifyNoInteractions(articles, drafts);
        } finally {
            sql.update("DELETE FROM agent_plan_document WHERE session_id = ?", sessionId);
            sql.update("DELETE FROM agent_session WHERE id = ?", sessionId);
        }
    }

    @Test
    void interruptedRepairRestoresApprovalForRetryAndPreservesTheCallerInterrupt() {
        createApproval(WritingTool.REPAIR_FINDING.id(), null);
        first.decide(USER, SESSION, approvalId, true);
        assertTrue(redis.expire(key, Duration.ofMinutes(1)));
        var cancellation = new StreamingCancelledException();
        try {
            assertSame(cancellation, assertThrows(StreamingCancelledException.class,
                    () -> first.executeOnce(USER, SESSION, approvalId, approval -> {
                        Thread.currentThread().interrupt();
                        throw cancellation;
                    })));
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(0, cancellation.getSuppressed().length);
        } finally {
            Thread.interrupted();
        }

        assertEquals(Status.APPROVED, second.read(USER, SESSION, approvalId).status());
        assertEquals(5, second.executeOnce(USER, SESSION, approvalId, approval -> Map.of("version", 5))
                .path("version").asInt());
        long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        assertTrue(ttl > 0 && ttl <= 60);
    }

    @Test
    void stoppingFromAnotherInstanceCancelsOnlyTheCurrentRepairAttempt() throws Exception {
        createApproval(WritingTool.REPAIR_FINDING.id(), null);
        first.decide(USER, SESSION, approvalId, true);
        var entered = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var worker = Executors.newSingleThreadExecutor();
        var tools = new ToolExecutor(second,
                mock(WritingPlanService.class), mock(WorkspaceToolActions.class), mock(ToolActivityUpdates.class));
        try {
            var execution = worker.submit(() -> first.executeOnce(USER, SESSION, approvalId, (approval, control) -> {
                control.onCancel(cancelled::countDown);
                entered.countDown();
                await(cancelled);
                control.throwIfCancelled();
                throw new AssertionError("A stopped repair must not finish");
            }));
            await(entered);
            assertTrue(tools.status(USER, SESSION, approvalId).canRequestStop());
            assertThrows(IllegalArgumentException.class, () -> tools.stopRepair(USER, SESSION + 1, approvalId));
            assertEquals(1, cancelled.getCount());
            assertTrue(tools.stopRepair(USER, SESSION, approvalId));
            var error = assertThrows(ExecutionException.class, () -> execution.get(5, TimeUnit.SECONDS));
            assertInstanceOf(StreamingCancelledException.class, error.getCause());
            assertEquals(Status.APPROVED, second.read(USER, SESSION, approvalId).status());
            assertFalse(second.stopRepair(USER, SESSION, approvalId));

            var result = first.executeOnce(USER, SESSION, approvalId, (approval, control) -> {
                control.throwIfCancelled();
                return Map.of("version", 5);
            });
            assertEquals(5, result.path("version").asInt());
            assertFalse(second.stopRepair(USER, SESSION, approvalId));
        } finally {
            worker.shutdownNow();
        }
    }

    @EnableTransactionManagement
    static class PlanTransactions {
    }

    private static LettuceConnectionFactory connect(int port) {
        var connection = new LettuceConnectionFactory("127.0.0.1", port);
        connection.afterPropertiesSet();
        return connection;
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "Timed out waiting for another test caller");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }
}
