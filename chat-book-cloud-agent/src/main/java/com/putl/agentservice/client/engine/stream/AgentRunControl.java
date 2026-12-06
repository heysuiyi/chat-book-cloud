package com.putl.agentservice.client.engine.stream;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public class AgentRunControl implements StreamingControl {
    private final String userId;
    private final Integer sessionId;
    private final String requestId;
    private final List<Runnable> callbacks = new ArrayList<>();
    private volatile String cancelReason;
    private volatile String remoteCancellationKey;
    private volatile Consumer<ModelDispatchStatus> observer = ignored -> {};
    private volatile BiConsumer<String, String> summaryObserver;
    private volatile Consumer<Boolean> reasoningObserver;
    private volatile Consumer<String> reasoningContentObserver;

    public AgentRunControl(String userId, Integer sessionId, String requestId) {
        this.userId = userId;
        this.sessionId = sessionId;
        this.requestId = requestId;
    }

    public String getUserId() { return userId; }
    public Integer getSessionId() { return sessionId; }
    public String getRequestId() { return requestId; }
    public String getCancelReason() { return cancelReason; }

    public boolean matches(String requestedId) {
        return requestedId == null || requestedId.equals(requestId);
    }

    public void observeDispatch(Consumer<ModelDispatchStatus> observer) {
        this.observer = observer;
    }

    public void observeReasoningSummary(BiConsumer<String, String> observer) {
        summaryObserver = observer;
    }

    public void observeReasoningState(Consumer<Boolean> observer) {
        reasoningObserver = observer;
    }

    @Override
    public void onReasoningState(boolean active) {
        var observer = reasoningObserver;
        if (observer != null && !isCancelled()) observer.accept(active);
    }

    public void observeReasoningContent(Consumer<String> observer) {
        reasoningContentObserver = observer;
    }

    @Override
    public void onReasoningContent(String delta) {
        var observer = reasoningContentObserver;
        if (observer != null && !isCancelled()) observer.accept(delta);
    }

    @Override
    public boolean wantsReasoningSummary() {
        return summaryObserver != null;
    }

    @Override
    public void onReasoningSummary(String itemId, String delta) {
        var observer = summaryObserver;
        if (observer != null && !isCancelled()) observer.accept(itemId, delta);
    }

    @Override
    public void onModelDispatch(ModelDispatchStatus status) {
        if (!isCancelled()) observer.accept(status);
    }

    @Override
    public String dispatchOwner() {
        return userId;
    }

    void watchRemoteCancellation(String key) {
        remoteCancellationKey = key;
    }

    @Override
    public String remoteCancellationKey() {
        return remoteCancellationKey;
    }

    public boolean cancel(String reason) {
        List<Runnable> pending;
        synchronized (this) {
            if (isCancelled()) return false;
            cancelReason = reason == null ? "cancelled" : reason;
            pending = List.copyOf(callbacks);
            callbacks.clear();
        }
        pending.forEach(this::runQuietly);
        return true;
    }

    @Override
    public boolean isCancelled() {
        return cancelReason != null;
    }

    @Override
    public void onCancel(Runnable action) {
        subscribeCancellation(action);
    }

    @Override
    public CancellationRegistration subscribeCancellation(Runnable action) {
        if (action == null) return () -> {};
        synchronized (this) {
            if (!isCancelled()) {
                callbacks.add(action);
                return () -> unsubscribe(action);
            }
        }
        runQuietly(action);
        return () -> {};
    }

    private synchronized void unsubscribe(Runnable action) {
        callbacks.remove(action);
    }

    private void runQuietly(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ignored) {
            // Cancellation must reach the other registered resources.
        }
    }
}
