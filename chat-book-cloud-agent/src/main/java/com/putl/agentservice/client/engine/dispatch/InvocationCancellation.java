package com.putl.agentservice.client.engine.dispatch;

import com.putl.agentservice.client.engine.stream.StreamingControl;

import java.util.ArrayList;
import java.util.List;

/** One supplier call owns its transport hooks and its worker interruption. */
final class InvocationCancellation implements StreamingControl {
    private final List<Runnable> hooks = new ArrayList<>();
    private boolean cancelled;
    private Thread worker;
    private final StreamingControl parent;

    InvocationCancellation(StreamingControl parent) {
        this.parent = parent;
    }

    @Override
    public boolean wantsReasoningSummary() {
        return parent.wantsReasoningSummary();
    }

    @Override
    public void onReasoningSummary(String itemId, String delta) {
        if (!isCancelled()) parent.onReasoningSummary(itemId, delta);
    }

    @Override
    public void onReasoningState(boolean active) {
        if (!isCancelled()) parent.onReasoningState(active);
    }

    @Override
    public void onReasoningContent(String delta) {
        if (!isCancelled()) parent.onReasoningContent(delta);
    }

    synchronized void attachWorker() {
        worker = Thread.currentThread();
        throwIfCancelled();
    }

    synchronized void detachWorker() {
        worker = null;
        hooks.clear();
    }

    @Override
    public synchronized boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void onCancel(Runnable action) {
        synchronized (this) {
            if (!cancelled) {
                hooks.add(action);
                return;
            }
        }
        action.run();
    }

    void cancel() {
        List<Runnable> actions;
        synchronized (this) {
            if (cancelled) return;
            cancelled = true;
            if (worker != null) worker.interrupt();
            actions = List.copyOf(hooks);
            hooks.clear();
        }
        for (Runnable action : actions) {
            try {
                action.run();
            } catch (RuntimeException ignored) {
                // Another hook or the transport may already have closed the response.
            }
        }
    }
}
