package com.putl.agentservice.client.engine.dispatch;

import java.util.List;
import java.util.Optional;

/** Selects and acquires one provider's capacity in the same operation. */
public interface ProviderPermits {
    Optional<Lease> tryAcquire(List<String> providers, String cancellationKey, Runnable onLost);

    default Optional<Lease> tryAcquire(List<String> providers, Runnable onLost) {
        return tryAcquire(providers, null, onLost);
    }

    interface Lease extends AutoCloseable {
        String providerId();

        boolean isUsable();

        @Override
        void close();
    }
}
