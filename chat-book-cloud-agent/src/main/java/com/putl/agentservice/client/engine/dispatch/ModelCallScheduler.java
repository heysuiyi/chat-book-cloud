package com.putl.agentservice.client.engine.dispatch;

import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.ModelDispatchProperties;
import jakarta.annotation.PreDestroy;
import online.putl.harness.call.AbstractCall;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static com.putl.agentservice.client.engine.dispatch.ModelDispatchException.Code.*;

@Component
public class ModelCallScheduler implements AutoCloseable {
    private final ModelDispatchProperties limits;
    private final ProviderPermits permits;
    private final ExecutorService workers;
    private final ScheduledExecutorService admissionPoller;
    private final Object lock = new Object();
    private final ArrayDeque<WaitingCall<?>> queue = new ArrayDeque<>();
    private final Set<WaitingCall<?>> admitted = new HashSet<>();
    private boolean closed;

    public ModelCallScheduler(ModelDispatchProperties limits, ProviderPermits permits) {
        limits.validate();
        this.limits = limits;
        this.permits = permits;
        var ids = new AtomicInteger();
        int size = limits.getWorkers();
        this.workers = new ThreadPoolExecutor(size, size, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(size),
                work -> new Thread(work, "agent-model-" + ids.incrementAndGet()));
        this.admissionPoller = Executors.newSingleThreadScheduledExecutor(work -> new Thread(work, "agent-admission"));
        admissionPoller.scheduleWithFixedDelay(this::pollCapacity, limits.getCapacityPollMs(),
                limits.getCapacityPollMs(), TimeUnit.MILLISECONDS);
    }

    public <T> T execute(List<Candidate<T>> candidates, boolean automatic, String owner, StreamingControl control) {
        return execute(candidates, automatic, owner, control, queueDeadline());
    }

    public long queueDeadline() {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limits.getWaitTimeoutMs());
    }

    public Capacity capacity() {
        synchronized (lock) {
            return new Capacity(admitted.size(), limits.getWorkers(), queue.size(), limits.getQueueCapacity());
        }
    }

    public record Capacity(int inFlight, int workerLimit, int queued, int queueLimit) {}

    public <T> T execute(List<Candidate<T>> candidates, boolean automatic, String owner, StreamingControl control, long deadline) {
        if (candidates.isEmpty()) throw new ModelDispatchException(MODEL_ROUTE_UNAVAILABLE);
        if (!automatic && candidates.size() != 1) throw new IllegalArgumentException("固定模型只能有一个候选");
        var call = new WaitingCall<>(List.copyOf(candidates), automatic ? null : candidates.get(0).providerId(),
                owner, deadline, control);
        try (var registration = control.subscribeCancellation(() -> cancel(call))) {
            Admission<T> granted = awaitAdmission(call, control);
            return executeGranted(call, granted);
        }
    }

    private <T> Admission<T> awaitAdmission(WaitingCall<T> call, StreamingControl control) {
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
            call.checkActive();
            if (call.deadlineNanos - System.nanoTime() <= 0) throw new ModelDispatchException(MODEL_QUEUE_TIMEOUT);
            drain();
            if (tryGrant(call, new HashSet<>())) return false;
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

    private void drain() {
        Set<String> fullProviders = new HashSet<>();
        var pending = queue.iterator();
        while (pending.hasNext()) {
            var call = pending.next();
            if (call.deadlineNanos - System.nanoTime() <= 0) {
                pending.remove();
                call.admission.completeExceptionally(new ModelDispatchException(MODEL_QUEUE_TIMEOUT));
            } else {
                try {
                    if (tryGrant(call, fullProviders)) pending.remove();
                } catch (StreamingCancelledException ex) {
                    pending.remove();
                    call.admission.completeExceptionally(ex);
                } catch (ModelDispatchException ex) {
                    failQueue(ex);
                    return;
                }
            }
        }
    }

    private void pollCapacity() {
        synchronized (lock) {
            if (!closed) drain();
        }
    }

    private <T> boolean tryGrant(WaitingCall<T> call, Set<String> fullProviders) {
        call.checkActive();
        if (admitted.size() >= limits.getWorkers()) return false;
        var providers = call.candidates.stream().map(Candidate::providerId).distinct()
                .filter(provider -> !fullProviders.contains(provider)).toList();
        if (providers.isEmpty()) return false;
        var lease = permits.tryAcquire(providers, call.cancellationKey, call::losePermit);
        if (lease.isEmpty()) {
            fullProviders.addAll(providers);
            return false;
        }
        var granted = lease.get();
        var candidate = call.candidates.stream().filter(value -> value.providerId().equals(granted.providerId()))
                .findFirst().orElseThrow();
        admitted.add(call);
        call.admission.complete(new Admission<>(candidate, granted));
        return true;
    }

    private <T> T executeGranted(WaitingCall<T> call, Admission<T> granted) {
        if (call.deadlineNanos - System.nanoTime() <= 0) {
            release(call, granted);
            throw new ModelDispatchException(MODEL_QUEUE_TIMEOUT);
        }
        Future<T> result;
        try {
            result = workers.submit(() -> {
                try {
                    return call.result().orElse(null);
                } catch (CancellationException cancelled) {
                    throw new StreamingCancelledException();
                } finally {
                    // 收到取消后仍须等传输层退出，才能把名额交给下一位作者。
                    Thread.interrupted();
                    release(call, granted);
                }
            });
        } catch (RejectedExecutionException ex) {
            release(call, granted);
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

    private void cancel(WaitingCall<?> call) {
        call.cancel();
        synchronized (lock) {
            if (queue.remove(call)) call.admission.completeExceptionally(new StreamingCancelledException());
        }
    }

    private void abandon(WaitingCall<?> call) {
        Admission<?> granted;
        synchronized (lock) {
            if (queue.remove(call) || call.admission.isCompletedExceptionally()) return;
            granted = call.admission.getNow(null);
        }
        if (granted != null) release(call, granted);
    }

    private void release(WaitingCall<?> call, Admission<?> granted) {
        granted.lease().close();
        synchronized (lock) {
            admitted.remove(call);
        }
    }

    private static RuntimeException invocationFailure(Throwable cause) {
        if (cause instanceof Error error) throw error;
        return cause instanceof RuntimeException runtime ? runtime : new IllegalStateException(cause);
    }

    @Override
    @PreDestroy
    public void close() {
        admissionPoller.shutdownNow();
        List<WaitingCall<?>> inFlight;
        synchronized (lock) {
            closed = true;
            failQueue(new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE));
            inFlight = List.copyOf(admitted);
        }
        inFlight.forEach(WaitingCall::cancel);
        workers.shutdown();
    }

    private void failQueue(ModelDispatchException failure) {
        queue.forEach(call -> call.admission.completeExceptionally(failure));
        queue.clear();
    }

    public record Candidate<T>(String providerId, String modelId, Function<StreamingControl, T> call) {
        T invoke(StreamingControl cancellation, StreamingControl parent) {
            parent.onModelDispatch(new ModelDispatchStatus(ModelDispatchStatus.Phase.RUNNING, providerId, modelId));
            cancellation.throwIfCancelled();
            return call.apply(cancellation);
        }
    }

    private record Admission<T>(Candidate<T> candidate, ProviderPermits.Lease lease) {}

    private enum Completion { SUCCEEDED, FAILED }

    /** 一次调度独享取消与清理回调。排队和租约属于应用，调用的终态由 Harness 决定。 */
    private static final class WaitingCall<T> extends AbstractCall<Completion, Optional<T>> {
        private final List<Candidate<T>> candidates;
        private final String fixedProvider;
        private final String owner;
        private final StreamingControl parent;
        private final CompletableFuture<Admission<T>> admission = new CompletableFuture<>();
        private final long deadlineNanos;
        private final String cancellationKey;
        private Thread worker;

        private WaitingCall(List<Candidate<T>> candidates, String fixedProvider, String owner,
                            long deadlineNanos, StreamingControl control) {
            this.candidates = candidates;
            this.fixedProvider = fixedProvider;
            this.owner = owner;
            this.deadlineNanos = deadlineNanos;
            this.cancellationKey = control.remoteCancellationKey();
            this.parent = control;
        }

        private void losePermit() {
            abort(new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE));
        }

        private void checkActive() {
            if (abortedByFailure()) throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
            if (isCancelled()) throw new StreamingCancelledException();
        }

        @Override
        protected Optional<T> execute() {
            var granted = admission.join();
            if (!granted.lease().isUsable()) throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
            synchronized (this) { worker = Thread.currentThread(); }
            onCancel(this::interruptWorker);
            try {
                checkActive();
                parent.throwIfCancelled();
                return Optional.ofNullable(granted.candidate().invoke(transport, parent));
            } finally {
                synchronized (this) { worker = null; }
            }
        }

        // 取消回调可能已取走，解绑后也不能中断线程池里的下一次调用。
        private synchronized void interruptWorker() {
            if (worker != null) worker.interrupt();
        }

        @Override protected Completion completed(Optional<T> result) { return Completion.SUCCEEDED; }
        @Override protected Completion failed(RuntimeException error) { return Completion.FAILED; }

        private final StreamingControl transport = new StreamingControl() {
            @Override public boolean isCancelled() { return WaitingCall.this.isCancelled(); }
            @Override public void onCancel(Runnable action) { WaitingCall.this.onCancel(action); }
            @Override public CancellationRegistration subscribeCancellation(Runnable action) {
                return WaitingCall.this.onCancel(action)::close;
            }
            @Override public boolean wantsReasoningSummary() { return parent.wantsReasoningSummary(); }
            @Override public void onReasoningSummary(String id, String delta) {
                if (!isCancelled()) parent.onReasoningSummary(id, delta);
            }
            @Override public void onReasoningState(boolean active) {
                if (!isCancelled()) parent.onReasoningState(active);
            }
            @Override public void onReasoningContent(String delta) {
                if (!isCancelled()) parent.onReasoningContent(delta);
            }
        };
    }
}
