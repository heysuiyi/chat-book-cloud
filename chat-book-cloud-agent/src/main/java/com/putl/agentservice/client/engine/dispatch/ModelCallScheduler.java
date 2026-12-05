package com.putl.agentservice.client.engine.dispatch;

import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.ModelDispatchProperties;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static com.putl.agentservice.client.engine.dispatch.ModelDispatchException.Code.*;

@Component
public class ModelCallScheduler implements AutoCloseable {
    private final ModelDispatchProperties limits;
    private final ExecutorService workers;
    private final Object lock = new Object();
    private final ArrayDeque<WaitingCall<?>> queue = new ArrayDeque<>();
    private final Map<String, Integer> runningByProvider = new HashMap<>();
    private final Set<WaitingCall<?>> admitted = new HashSet<>();
    private boolean closed;

    public ModelCallScheduler(ModelDispatchProperties limits) {
        limits.validate();
        this.limits = limits;
        var ids = new AtomicInteger();
        int size = limits.getWorkers();
        this.workers = new ThreadPoolExecutor(size, size, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(size),
                work -> new Thread(work, "agent-model-" + ids.incrementAndGet()));
    }

    public <T> T execute(List<Candidate<T>> candidates, boolean automatic, String owner, StreamingControl control) {
        return execute(candidates, automatic, owner, control, queueDeadline());
    }

    public long queueDeadline() {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limits.getWaitTimeoutMs());
    }

    public <T> T execute(List<Candidate<T>> candidates, boolean automatic, String owner, StreamingControl control, long deadline) {
        if (candidates.isEmpty()) throw new ModelDispatchException(MODEL_ROUTE_UNAVAILABLE);
        if (!automatic && candidates.size() != 1) throw new IllegalArgumentException("固定模型只能有一个候选");
        var call = new WaitingCall<>(List.copyOf(candidates), automatic ? null : candidates.get(0).providerId(), owner, deadline);
        try (var registration = control.subscribeCancellation(() -> cancel(call))) {
            Candidate<T> granted = awaitAdmission(call, control);
            return executeGranted(call, granted, control);
        }
    }

    private <T> Candidate<T> awaitAdmission(WaitingCall<T> call, StreamingControl control) {
        boolean queued = admit(call);
        if (!queued) return call.admission.getNow(null);
        try {
            control.onModelDispatch(new ModelDispatchStatus(ModelDispatchStatus.Phase.QUEUED, call.fixedProvider, null));
            long remaining = call.deadlineNanos - System.nanoTime();
            return call.admission.get(Math.max(0, remaining), TimeUnit.NANOSECONDS);
        } catch (TimeoutException ex) {
            abandon(call);
            throw new ModelDispatchException(MODEL_QUEUE_TIMEOUT);
        } catch (InterruptedException ex) {
            abandon(call);
            Thread.currentThread().interrupt();
            throw new StreamingCancelledException();
        } catch (ExecutionException ex) {
            throw invocationFailure(ex.getCause());
        } catch (RuntimeException ex) {
            abandon(call);
            throw ex;
        }
    }

    private <T> boolean admit(WaitingCall<T> call) {
        synchronized (lock) {
            if (closed) throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
            call.cancellation.throwIfCancelled();
            if (call.deadlineNanos - System.nanoTime() <= 0) throw new ModelDispatchException(MODEL_QUEUE_TIMEOUT);
            var next = available(call.candidates);
            if (next != null) {
                grant(call, next);
                return false;
            }
            if (queue.size() >= limits.getQueueCapacity() || queueAtLimit(call)) {
                throw new ModelDispatchException(MODEL_QUEUE_FULL);
            }
            queue.addLast(call);
            return true;
        }
    }

    private boolean queueAtLimit(WaitingCall<?> call) {
        long sameRoute = queue.stream().filter(waiting -> java.util.Objects.equals(waiting.fixedProvider, call.fixedProvider)).count();
        int routeLimit = call.fixedProvider == null ? limits.getAutoQueueCapacity() : limits.getProviderQueueCapacity();
        return sameRoute >= routeLimit || (call.owner != null && queue.stream()
                .filter(waiting -> call.owner.equals(waiting.owner)).count() >= limits.getUserQueueCapacity());
    }

    private <T> Candidate<T> available(List<Candidate<T>> candidates) {
        if (admitted.size() >= limits.getWorkers()) return null;
        Candidate<T> best = null;
        double utilization = 1;
        for (var candidate : candidates) {
            double load = (double) runningByProvider.getOrDefault(candidate.providerId(), 0) / limits.limitFor(candidate.providerId());
            if (load < utilization) {
                best = candidate;
                utilization = load;
            }
        }
        return best;
    }

    private <T> void grant(WaitingCall<T> call, Candidate<T> candidate) {
        admitted.add(call);
        runningByProvider.merge(candidate.providerId(), 1, Integer::sum);
        call.admission.complete(candidate);
    }

    private void drain() {
        var pending = queue.iterator();
        while (pending.hasNext()) {
            var call = pending.next();
            if (call.deadlineNanos - System.nanoTime() <= 0) {
                pending.remove();
                call.admission.completeExceptionally(new ModelDispatchException(MODEL_QUEUE_TIMEOUT));
            } else if (tryGrant(call)) {
                pending.remove();
            }
        }
    }

    private <T> boolean tryGrant(WaitingCall<T> call) {
        var candidate = available(call.candidates);
        if (candidate == null) return false;
        grant(call, candidate);
        return true;
    }

    private <T> T executeGranted(WaitingCall<T> call, Candidate<T> candidate, StreamingControl control) {
        var result = new CompletableFuture<T>();
        try {
            workers.execute(() -> run(call, candidate, control, result));
        } catch (RejectedExecutionException ex) {
            release(call, candidate);
            throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
        }
        try {
            return result.get();
        } catch (InterruptedException ex) {
            cancel(call);
            Thread.currentThread().interrupt();
            throw new StreamingCancelledException();
        } catch (ExecutionException ex) {
            throw invocationFailure(ex.getCause());
        }
    }

    private <T> void run(WaitingCall<T> call, Candidate<T> candidate, StreamingControl parent, CompletableFuture<T> result) {
        T value = null;
        Throwable failure = null;
        try {
            call.cancellation.attachWorker();
            parent.throwIfCancelled();
            value = candidate.invoke(call.cancellation, parent);
            call.cancellation.throwIfCancelled();
        } catch (Throwable ex) {
            failure = call.cancellation.isCancelled() ? new StreamingCancelledException() : ex;
        } finally {
            call.cancellation.detachWorker();
            Thread.interrupted();
            release(call, candidate);
        }
        if (failure == null) result.complete(value);
        else result.completeExceptionally(failure);
    }

    private void cancel(WaitingCall<?> call) {
        synchronized (lock) {
            if (queue.remove(call)) call.admission.completeExceptionally(new StreamingCancelledException());
        }
        call.cancellation.cancel();
    }

    private void abandon(WaitingCall<?> call) {
        synchronized (lock) {
            if (queue.remove(call) || call.admission.isCompletedExceptionally()) return;
            Candidate<?> candidate = call.admission.getNow(null);
            if (candidate != null) release(call, candidate);
        }
    }

    private void release(WaitingCall<?> call, Candidate<?> candidate) {
        synchronized (lock) {
            if (!admitted.remove(call)) return;
            runningByProvider.compute(candidate.providerId(), (provider, count) -> count == 1 ? null : count - 1);
            if (!closed) drain();
        }
    }

    private static RuntimeException invocationFailure(Throwable cause) {
        if (cause instanceof Error error) throw error;
        return cause instanceof RuntimeException runtime ? runtime : new IllegalStateException(cause);
    }

    @Override
    @PreDestroy
    public void close() {
        List<WaitingCall<?>> inFlight;
        synchronized (lock) {
            closed = true;
            queue.forEach(call -> call.admission.completeExceptionally(new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE)));
            queue.clear();
            inFlight = List.copyOf(admitted);
        }
        inFlight.forEach(call -> call.cancellation.cancel());
        workers.shutdown();
    }

    public record Candidate<T>(String providerId, String modelId, Function<StreamingControl, T> call) {
        T invoke(StreamingControl cancellation, StreamingControl parent) {
            parent.onModelDispatch(new ModelDispatchStatus(ModelDispatchStatus.Phase.RUNNING, providerId, modelId));
            cancellation.throwIfCancelled();
            return call.apply(cancellation);
        }
    }

    private static final class WaitingCall<T> {
        private final List<Candidate<T>> candidates;
        private final String fixedProvider;
        private final String owner;
        private final InvocationCancellation cancellation = new InvocationCancellation();
        private final CompletableFuture<Candidate<T>> admission = new CompletableFuture<>();
        private final long deadlineNanos;

        private WaitingCall(List<Candidate<T>> candidates, String fixedProvider, String owner, long deadlineNanos) {
            this.candidates = candidates;
            this.fixedProvider = fixedProvider;
            this.owner = owner;
            this.deadlineNanos = deadlineNanos;
        }
    }
}
