package com.putl.agentservice.client.engine.dispatch;

import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.ModelDispatchProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "AGENT_TEST_REDIS_PORT", matches = "[0-9]+")
@Timeout(20)
class RedisProviderPermitsTest {
    @Test
    void twoInstancesShareProviderCapacityWhileKeepingTheirOwnWorkerLimits() throws Exception {
        String scope = scope();
        try (var first = node(scope, 2, 2); var second = node(scope, 1, 2)) {
            var callers = Executors.newFixedThreadPool(4);
            var fixedQueued = new CountDownLatch(1);
            var firstStarted = new CountDownLatch(2);
            var autoStarted = new CountDownLatch(1);
            var releaseFirst = new CountDownLatch(1);
            var releaseAuto = new CountDownLatch(1);
            var fixed = new AgentRunControl("some-user", 1, "fixed");
            fixed.observeDispatch(status -> {
                if (status.phase() == ModelDispatchStatus.Phase.QUEUED) fixedQueued.countDown();
            });
            try {
                var held = List.of(candidate("openai", firstStarted, releaseFirst));
                var firstCall = callers.submit(() -> first.scheduler().execute(held, false, null, StreamingControl.noop()));
                var secondCall = callers.submit(() -> first.scheduler().execute(held, false, null, StreamingControl.noop()));
                assertTrue(firstStarted.await(4, TimeUnit.SECONDS));
                var fixedCall = callers.submit(() -> second.scheduler().execute(
                        List.of(new ModelCallScheduler.Candidate<>("openai", "test", ignored -> "fixed")),
                        false, "some-user", fixed));
                assertTrue(fixedQueued.await(4, TimeUnit.SECONDS));
                var autoCall = callers.submit(() -> second.scheduler().execute(List.of(
                        candidate("openai", autoStarted, releaseAuto), candidate("deepseek", autoStarted, releaseAuto)),
                        true, "another-user", StreamingControl.noop()));
                assertTrue(autoStarted.await(4, TimeUnit.SECONDS));
                assertFalse(fixedCall.isDone());

                releaseFirst.countDown();
                assertEquals("openai", firstCall.get(4, TimeUnit.SECONDS));
                assertEquals("openai", secondCall.get(4, TimeUnit.SECONDS));
                assertFalse(fixedCall.isDone(), "The second instance still uses its only worker");
                releaseAuto.countDown();
                assertEquals("deepseek", autoCall.get(4, TimeUnit.SECONDS));
                assertEquals("fixed", fixedCall.get(4, TimeUnit.SECONDS));
            } finally {
                releaseFirst.countDown();
                releaseAuto.countDown();
                callers.shutdownNow();
            }
        }
    }

    @Test
    void runningLeasesRenewAndADeadOwnerExpiresWithoutRevokingItsReplacement() throws Exception {
        String scope = scope();
        try (var first = node(scope, 1, 1); var second = node(scope, 1, 1)) {
            var abandoned = first.permits().tryAcquire(List.of("openai"), () -> {}).orElseThrow();
            Thread.sleep(850);
            assertTrue(abandoned.isUsable());
            assertTrue(second.permits().tryAcquire(List.of("openai"), () -> {}).isEmpty());

            first.permits().stopRenewal();
            var replacement = awaitPermit(second.permits());
            try (replacement) {
                abandoned.close();
                assertTrue(replacement.isUsable());
                assertTrue(second.permits().tryAcquire(List.of("openai"), () -> {}).isEmpty());
            }
            try (var afterRelease = second.permits().tryAcquire(List.of("openai"), () -> {}).orElseThrow()) {
                assertEquals("openai", afterRelease.providerId());
            }
        }
    }

    @Test
    void slowAdmissionRechecksAnExistingLeaseButCannotResurrectAnExpiredOne() {
        String scope = scope();
        try (var node = node(scope, 1, 1)) {
            var props = new ModelDispatchProperties();
            props.setRedisScope(scope);
            props.setProviderConcurrency(1);
            props.setLeaseMs(300);
            props.setRenewalMs(50);
            for (boolean delayReply : List.of(false, true)) {
                var redis = new StringRedisTemplate(node.redis()) {
                    @Override
                    public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
                        boolean acquire = script.getResultType() == Long.class;
                        if (acquire && !delayReply) assertDoesNotThrow(() -> Thread.sleep(400));
                        T result = super.execute(script, keys, args);
                        if (acquire && delayReply) assertDoesNotThrow(() -> Thread.sleep(400));
                        return result;
                    }
                };
                var permits = new RedisProviderPermits(redis, props);
                try {
                    if (delayReply) {
                        assertThrows(ModelDispatchException.class, () -> permits.tryAcquire(List.of("openai"), () -> {}));
                    } else {
                        try (var lease = permits.tryAcquire(List.of("openai"), () -> {}).orElseThrow()) {
                            assertTrue(lease.isUsable());
                            assertTrue(node.permits().tryAcquire(List.of("openai"), () -> {}).isEmpty());
                        }
                    }
                } finally {
                    permits.stopRenewal();
                }
            }
        }
    }

    @Test
    void differentlyConfiguredInstancesCannotRaiseAnExistingGlobalLimit() {
        String scope = scope();
        try (var first = node(scope, 1, 1); var second = node(scope, 1, 2);
             var lease = first.permits().tryAcquire(List.of("openai"), () -> {}).orElseThrow()) {
            var failure = assertThrows(ModelDispatchException.class,
                    () -> second.permits().tryAcquire(List.of("openai"), () -> {}));
            assertEquals(ModelDispatchException.Code.MODEL_EXECUTOR_UNAVAILABLE, failure.code());
        }
    }

    @Test
    void aRemoteStopBlocksRedisAdmissionBeforeTheOriginPolls() throws Exception {
        String scope = scope();
        try (var origin = node(scope, 1, 1); var receiver = node(scope, 1, 1);
             var originCancellation = cancellation(origin, scope, 60000);
             var receiverCancellation = cancellation(receiver, scope, 25);
             var occupied = receiver.permits().tryAcquire(List.of("openai"), () -> {}).orElseThrow()) {
            var kind = DistributedRunCancellation.Kind.CHAT;
            var run = new AgentRunControl("writer", 7, "queued");
            var queued = new CountDownLatch(1);
            var calls = new AtomicInteger();
            run.observeDispatch(status -> {
                if (status.phase() == ModelDispatchStatus.Phase.QUEUED) queued.countDown();
            });
            var callers = Executors.newSingleThreadExecutor();
            try (var watch = originCancellation.watch(kind, run)) {
                var pending = callers.submit(() -> origin.scheduler().execute(List.of(
                        new ModelCallScheduler.Candidate<>("openai", "test", ignored -> calls.incrementAndGet())),
                        false, run.getUserId(), run));
                assertTrue(queued.await(4, TimeUnit.SECONDS));
                receiverCancellation.stop(kind, "another-user", 7, "queued");
                assertFalse(pending.isDone());
                receiverCancellation.stop(kind, "writer", 7, "queued");
                occupied.close();
                assertInstanceOf(StreamingCancelledException.class,
                        assertThrows(ExecutionException.class, () -> pending.get(4, TimeUnit.SECONDS)).getCause());
                assertEquals(0, calls.get());
            } finally {
                callers.shutdownNow();
            }
        }
    }

    @Test
    void remoteRunningCancellationHoldsTheLeaseUntilTheTransportCloses() throws Exception {
        String scope = scope();
        try (var origin = node(scope, 1, 1); var receiver = node(scope, 1, 1);
             var originCancellation = cancellation(origin, scope, 25);
             var receiverCancellation = cancellation(receiver, scope, 25)) {
            var kind = DistributedRunCancellation.Kind.DRAFT;
            var run = new AgentRunControl("writer", 7, "running");
            var started = new CountDownLatch(1);
            var cancelReceived = new CountDownLatch(1);
            var transportClosed = new Semaphore(0);
            var callers = Executors.newSingleThreadExecutor();
            try (var watch = originCancellation.watch(kind, run)) {
                var active = callers.submit(() -> origin.scheduler().execute(List.of(
                        new ModelCallScheduler.Candidate<>("openai", "test", control -> {
                            control.onCancel(cancelReceived::countDown);
                            started.countDown();
                            transportClosed.acquireUninterruptibly();
                            control.throwIfCancelled();
                            return "unexpected";
                        })), false, run.getUserId(), run));
                assertTrue(started.await(4, TimeUnit.SECONDS));
                receiverCancellation.stop(kind, "writer", 7, "running");
                assertTrue(cancelReceived.await(4, TimeUnit.SECONDS));
                assertTrue(receiver.permits().tryAcquire(List.of("openai"), () -> {}).isEmpty());
                transportClosed.release();
                assertInstanceOf(StreamingCancelledException.class,
                        assertThrows(ExecutionException.class, () -> active.get(4, TimeUnit.SECONDS)).getCause());
                try (var next = receiver.permits().tryAcquire(List.of("openai"), () -> {}).orElseThrow()) {
                    assertEquals("openai", next.providerId());
                }
            } finally {
                transportClosed.release();
                callers.shutdownNow();
            }
            receiverCancellation.stop(kind, "writer", 7, "not-started");
            var early = new AgentRunControl("writer", 7, "not-started");
            try (var watch = originCancellation.watch(kind, early)) {
                assertTrue(early.isCancelled());
            }
        }
    }

    private static ProviderPermits.Lease awaitPermit(RedisProviderPermits permits) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        do {
            var acquired = permits.tryAcquire(List.of("openai"), () -> {});
            if (acquired.isPresent()) return acquired.get();
            Thread.sleep(30);
        } while (deadline - System.nanoTime() > 0);
        throw new AssertionError("Abandoned model lease did not expire");
    }

    private static ModelCallScheduler.Candidate<String> candidate(String provider, CountDownLatch started,
                                                                   CountDownLatch release) {
        return new ModelCallScheduler.Candidate<>(provider, "test", control -> {
            started.countDown();
            try {
                assertTrue(release.await(6, TimeUnit.SECONDS));
                return provider;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        });
    }

    private static String scope() {
        return "test-" + UUID.randomUUID();
    }

    private static DistributedRunCancellation cancellation(Node node, String scope, long pollMs) {
        var props = new ModelDispatchProperties();
        props.setRedisScope(scope);
        props.setCapacityPollMs(pollMs);
        return new DistributedRunCancellation(new StringRedisTemplate(node.redis()), props);
    }

    private static Node node(String scope, int workers, int providerConcurrency) {
        var redis = new LettuceConnectionFactory("127.0.0.1", Integer.parseInt(System.getenv("AGENT_TEST_REDIS_PORT")));
        redis.afterPropertiesSet();
        var props = new ModelDispatchProperties();
        props.setRedisScope(scope);
        props.setWorkers(workers);
        props.setProviderConcurrency(providerConcurrency);
        props.setLeaseMs(600);
        props.setRenewalMs(100);
        props.setCapacityPollMs(25);
        var permits = new RedisProviderPermits(new StringRedisTemplate(redis), props);
        return new Node(redis, permits, new ModelCallScheduler(props, permits));
    }

    private record Node(LettuceConnectionFactory redis, RedisProviderPermits permits, ModelCallScheduler scheduler)
            implements AutoCloseable {
        @Override
        public void close() {
            scheduler.close();
            permits.stopRenewal();
            redis.destroy();
        }
    }
}
