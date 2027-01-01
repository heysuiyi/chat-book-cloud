package com.putl.agentservice.client.engine.dispatch;

import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.ModelDispatchProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static com.putl.agentservice.client.engine.dispatch.ModelDispatchException.Code.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class ModelCallSchedulerTest {
    private final ExecutorService callers = Executors.newFixedThreadPool(80);

    @AfterEach
    void closeCallers() {
        callers.shutdownNow();
    }

    @Test
    void autoUsesOtherProviderWhileFixedRequestStaysInItsQueueAndCanBeCancelled() throws Exception {
        try (var scheduler = scheduler(2, 1, 4, 3000)) {
            var occupied = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            Future<String> first = callers.submit(() -> scheduler.execute(List.of(candidate("openai", control -> {
                occupied.countDown();
                await(release);
                return "first";
            })), false, "first-user", StreamingControl.noop()));
            await(occupied);
            var fixed = queuedControl("fixed-user");
            var starts = new AtomicInteger();
            Future<String> pending = callers.submit(() -> scheduler.execute(List.of(candidate("openai", control -> {
                starts.incrementAndGet();
                return "unexpected";
            })), false, "fixed-user", fixed.control()));
            await(fixed.queued());

            assertEquals("deepseek", scheduler.execute(List.of(candidate("openai", control -> "openai"),
                    candidate("deepseek", control -> "deepseek")), true, "auto-user", StreamingControl.noop()));
            fixed.control().cancel("user stopped");
            assertInstanceOf(StreamingCancelledException.class,
                    assertThrows(ExecutionException.class, () -> pending.get(3, TimeUnit.SECONDS)).getCause());
            assertEquals(0, starts.get());
            release.countDown();
            assertEquals("first", first.get(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void aFullQueueRejectsAndAnExpiredEntryNeverCallsTheProvider() throws Exception {
        try (var scheduler = scheduler(1, 1, 1, 700)) {
            var occupied = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            Future<String> first = callers.submit(() -> scheduler.execute(List.of(candidate("openai", control -> {
                occupied.countDown();
                await(release);
                return "first";
            })), false, "first-user", StreamingControl.noop()));
            await(occupied);
            var pending = queuedControl("pending-user");
            var starts = new AtomicInteger();
            var blocked = List.of(candidate("openai", control -> {
                starts.incrementAndGet();
                return "started";
            }));
            Future<String> waiting = callers.submit(() -> scheduler.execute(blocked, false, "pending-user", pending.control()));
            await(pending.queued());

            assertEquals(MODEL_QUEUE_FULL, assertThrows(ModelDispatchException.class, () ->
                    scheduler.execute(blocked, false, "other-user", StreamingControl.noop())).code());
            var timeout = assertInstanceOf(ModelDispatchException.class,
                    assertThrows(ExecutionException.class, () -> waiting.get(3, TimeUnit.SECONDS)).getCause());
            assertEquals(MODEL_QUEUE_TIMEOUT, timeout.code());
            assertEquals(0, starts.get());
            release.countDown();
            first.get(3, TimeUnit.SECONDS);
            assertEquals("started", scheduler.execute(blocked, false, "other-user", StreamingControl.noop()));
        }
    }

    @Test
    void cancellingAnActiveCallKeepsItsSlotUntilTheTransportUnwinds() throws Exception {
        try (var scheduler = scheduler(2, 1, 0, 3000)) {
            var active = new AgentRunControl("user", 1, "active");
            var started = new CountDownLatch(1);
            var transportNotified = new CountDownLatch(1);
            var transportClosed = new Semaphore(0);
            Future<String> first = callers.submit(() -> scheduler.execute(List.of(candidate("openai", control -> {
                control.onCancel(transportNotified::countDown);
                started.countDown();
                transportClosed.acquireUninterruptibly();
                control.throwIfCancelled();
                return "closed";
            })), false, "user", active));
            await(started);
            try {
                active.cancel("stop");
                await(transportNotified);
                assertEquals(MODEL_QUEUE_FULL, assertThrows(ModelDispatchException.class, () ->
                        scheduler.execute(List.of(candidate("openai", control -> "too soon")),
                                false, "next", StreamingControl.noop())).code());
            } finally {
                transportClosed.release();
            }
            assertInstanceOf(StreamingCancelledException.class,
                    assertThrows(ExecutionException.class, () -> first.get(3, TimeUnit.SECONDS)).getCause());
            assertEquals("next", scheduler.execute(List.of(candidate("openai", control -> "next")),
                    false, "next", StreamingControl.noop()));
        }
    }

    @Test
    void cancellingTheFallbackOnlyClosesTheActiveTransport() throws Exception {
        try (var scheduler = scheduler(1, 1, 0, 3000)) {
            var active = new AgentRunControl("user", 1, "fallback");
            var fallbackStarted = new CountDownLatch(1);
            var closed = new CountDownLatch(1);
            var original = new AtomicInteger();
            var invocation = callers.submit(() -> scheduler.execute(List.of(candidate("openai", control -> {
                try (var ignored = control.subscribeCancellation(original::incrementAndGet)) {
                    control.throwIfCancelled();
                }
                control.onCancel(() -> { throw new IllegalStateException("关闭失败"); });
                control.onCancel(closed::countDown);
                fallbackStarted.countDown();
                try {
                    closed.await();
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                return "late";
            })), false, "user", active));
            await(fallbackStarted);
            active.cancel("stop");
            await(closed);
            assertEquals(0, original.get());
            assertInstanceOf(StreamingCancelledException.class,
                    assertThrows(ExecutionException.class, () -> invocation.get(3, TimeUnit.SECONDS)).getCause());
        }
    }

    @Test
    void aBurstOfThreeHundredRequestsRespectsBothConcurrencyLimits() throws Exception {
        try (var scheduler = scheduler(6, 4, 40, 3000)) {
            var openai = new AtomicInteger();
            var deepseek = new AtomicInteger();
            var peak = new AtomicInteger();
            var peakOpenai = new AtomicInteger();
            var peakDeepseek = new AtomicInteger();
            var active = new AtomicInteger();
            var firstWave = new CountDownLatch(6);
            var overloaded = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var candidates = List.of(
                    candidate("openai", work(openai, peakOpenai, active, peak, firstWave, release)),
                    candidate("deepseek", work(deepseek, peakDeepseek, active, peak, firstWave, release)));
            List<Future<Boolean>> results = new ArrayList<>();
            for (int request = 0; request < 300; request++) {
                int id = request;
                results.add(callers.submit(() -> {
                    try {
                        scheduler.execute(candidates, true, "user-" + id, StreamingControl.noop());
                        return true;
                    } catch (ModelDispatchException ex) {
                        assertEquals(MODEL_QUEUE_FULL, ex.code());
                        overloaded.countDown();
                        return false;
                    }
                }));
            }
            await(firstWave);
            await(overloaded);
            release.countDown();
            long completed = 0;
            for (var result : results) {
                if (result.get(5, TimeUnit.SECONDS)) completed++;
            }
            assertTrue(completed >= 6 && completed < 300);
            assertEquals(6, peak.get());
            assertTrue(peakOpenai.get() <= 4);
            assertTrue(peakDeepseek.get() <= 3);
        }
    }

    private Function<StreamingControl, String> work(AtomicInteger provider, AtomicInteger providerPeak,
                                                     AtomicInteger running, AtomicInteger peak,
                                                     CountDownLatch firstWave, CountDownLatch release) {
        return control -> {
            providerPeak.accumulateAndGet(provider.incrementAndGet(), Math::max);
            peak.accumulateAndGet(running.incrementAndGet(), Math::max);
            firstWave.countDown();
            try {
                await(release);
                return "ok";
            } finally {
                running.decrementAndGet();
                provider.decrementAndGet();
            }
        };
    }

    private ModelCallScheduler scheduler(int size, int providerLimit, int queueSize, int waitMs) {
        var limits = new ModelDispatchProperties();
        limits.setWorkers(size);
        limits.setProviderConcurrency(providerLimit);
        limits.setQueueCapacity(queueSize);
        limits.setProviderQueueCapacity(queueSize);
        limits.setAutoQueueCapacity(queueSize);
        limits.setWaitTimeoutMs(waitMs);
        if (size == 6) limits.setProviderLimits(Map.of("deepseek", 3));
        return new ModelCallScheduler(limits, new InMemoryProviderPermits(limits));
    }

    private ModelCallScheduler.Candidate<String> candidate(String provider, Function<StreamingControl, String> work) {
        return new ModelCallScheduler.Candidate<>(provider, provider + "-test", work);
    }

    private QueuedControl queuedControl(String owner) {
        var control = new AgentRunControl(owner, 1, owner);
        var queued = new CountDownLatch(1);
        control.observeDispatch(status -> {
            if (status.phase() == ModelDispatchStatus.Phase.QUEUED) queued.countDown();
        });
        return new QueuedControl(control, queued);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(4, TimeUnit.SECONDS));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }

    private record QueuedControl(AgentRunControl control, CountDownLatch queued) {}
}
