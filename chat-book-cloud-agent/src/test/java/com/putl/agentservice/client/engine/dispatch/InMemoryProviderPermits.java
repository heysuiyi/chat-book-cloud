package com.putl.agentservice.client.engine.dispatch;

import com.putl.agentservice.config.ModelDispatchProperties;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

public class InMemoryProviderPermits implements ProviderPermits {
    private final ModelDispatchProperties settings;
    private final Map<String, Integer> active = new HashMap<>();

    public InMemoryProviderPermits(ModelDispatchProperties settings) {
        this.settings = settings;
    }

    @Override
    public synchronized Optional<Lease> tryAcquire(List<String> providers, String cancellationKey, Runnable onLost) {
        return providers.stream().filter(provider -> remaining(provider) > 0)
                .max(Comparator.comparingInt(this::remaining)).map(this::grant);
    }

    private int remaining(String provider) {
        return settings.limitFor(provider) - active.getOrDefault(provider, 0);
    }

    private Lease grant(String provider) {
        active.merge(provider, 1, Integer::sum);
        return new Lease() {
            private final AtomicBoolean closed = new AtomicBoolean();

            @Override public String providerId() { return provider; }
            @Override public boolean isUsable() { return !closed.get(); }

            @Override
            public void close() {
                if (closed.compareAndSet(false, true)) release(provider);
            }
        };
    }

    private synchronized void release(String provider) {
        active.compute(provider, (key, count) -> count == 1 ? null : count - 1);
    }
}
