package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.tool.ToolApprovalService.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "AGENT_TEST_REDIS_PORT", matches = "[0-9]+")
class ToolApprovalRedisTest {
    private static final String USER = "8";
    private static final int SESSION = 12;

    private LettuceConnectionFactory firstConnection;
    private LettuceConnectionFactory secondConnection;
    private StringRedisTemplate redis;
    private ToolApprovalService first;
    private ToolApprovalService second;
    private String approvalId;
    private String key;

    @BeforeEach
    void openTwoClientsForTheSameApproval() {
        int port = Integer.parseInt(System.getenv("AGENT_TEST_REDIS_PORT"));
        firstConnection = connect(port);
        secondConnection = connect(port);
        redis = new StringRedisTemplate(firstConnection);
        first = new ToolApprovalService(redis);
        second = new ToolApprovalService(new StringRedisTemplate(secondConnection));
        approvalId = first.request(USER, DraftTools.REVISE_DRAFT, SESSION, 4, null);
        key = "chatbook:tool-approval:v1:" + USER + ":" + approvalId;
    }

    @AfterEach
    void closeClientsAndRemoveOnlyTheTestApproval() {
        try {
            if (key != null) redis.delete(key);
        } finally {
            if (firstConnection != null) firstConnection.destroy();
            if (secondConnection != null) secondConnection.destroy();
        }
    }

    @Test
    void oneClientExecutesAndBothCanReplayTheReceiptWithoutExtendingTheTtl() throws Exception {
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
        assertThrows(IllegalArgumentException.class, () -> second.executeOnce(USER, SESSION, approvalId,
                approval -> { throw new AssertionError("An expired approval cannot execute again"); }));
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
