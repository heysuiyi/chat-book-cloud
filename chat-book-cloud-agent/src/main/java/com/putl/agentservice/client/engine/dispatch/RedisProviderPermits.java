package com.putl.agentservice.client.engine.dispatch;

import com.putl.agentservice.config.ModelDispatchProperties;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.putl.agentservice.client.engine.dispatch.ModelDispatchException.Code.MODEL_EXECUTOR_UNAVAILABLE;

@Component
public class RedisProviderPermits implements ProviderPermits {
    private static final Logger log = LoggerFactory.getLogger(RedisProviderPermits.class);
    private static final DefaultRedisScript<Long> ACQUIRE = script("redis/model-permit-acquire.lua", Long.class);
    private static final DefaultRedisScript<List> RENEW = script("redis/model-permit-renew.lua", List.class);
    private final StringRedisTemplate redis;
    private final ModelDispatchProperties settings;
    private final String prefix;
    private final ConcurrentHashMap<String, RedisLease> leases = new ConcurrentHashMap<>();
    private final ScheduledExecutorService renewal;

    public RedisProviderPermits(StringRedisTemplate redis, ModelDispatchProperties settings) {
        settings.validate();
        this.redis = redis;
        this.settings = settings;
        this.prefix = RedisDispatchKeys.prefix(settings.getRedisScope());
        this.renewal = Executors.newScheduledThreadPool(2, work -> new Thread(work, "agent-permit-maintenance"));
        renewal.scheduleWithFixedDelay(this::renewLeases, settings.getRenewalMs(), settings.getRenewalMs(), TimeUnit.MILLISECONDS);
        renewal.scheduleWithFixedDelay(this::cancelExpired, settings.getRenewalMs(), settings.getRenewalMs(), TimeUnit.MILLISECONDS);
    }

    @Override
    public Optional<Lease> tryAcquire(List<String> providers, String cancellationKey, Runnable onLost) {
        if (providers.isEmpty()) return Optional.empty();
        String token = UUID.randomUUID().toString();
        List<String> keys = new ArrayList<>();
        keys.add(prefix + "limits");
        keys.add(cancellationKey == null ? prefix + "no-cancellation" : cancellationKey);
        List<String> args = new ArrayList<>();
        args.add(token);
        args.add(Long.toString(settings.getLeaseMs()));
        args.add(cancellationKey == null ? "0" : "1");
        for (String provider : providers) {
            keys.add(prefix + "permits:" + provider);
            args.add(Integer.toString(settings.limitFor(provider)));
        }
        long validUntil = localDeadline();
        Long result;
        try {
            result = redis.execute(ACQUIRE, keys, args.toArray());
        } catch (DataAccessException ex) {
            throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
        }
        if (Long.valueOf(-2).equals(result)) throw new StreamingCancelledException();
        if (result == null || result < 0 || result > providers.size()) {
            log.warn("Redis model permit admission failed. scope={}, providers={}, result={}",
                    settings.getRedisScope(), providers, result);
            throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
        }
        if (result == 0) return Optional.empty();
        int index = result.intValue();
        var lease = new RedisLease(providers.get(index - 1), keys.get(index + 1), token, validUntil, onLost);
        // 建连可能耗尽本地租期。只向 Redis 续租仍归当前令牌所有且尚未到期的名额。
        if (validUntil - System.nanoTime() <= TimeUnit.MILLISECONDS.toNanos(settings.getRenewalMs())) {
            long renewedUntil = localDeadline();
            if (!renew(List.of(lease)).equals(List.of(1L))) {
                lease.close();
                throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
            }
            lease.validUntilNanos = renewedUntil;
        }
        leases.put(token, lease);
        if (renewal.isShutdown() || !lease.isUsable()) {
            lease.close();
            throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
        }
        return Optional.of(lease);
    }

    private void renewLeases() {
        var snapshot = List.copyOf(leases.values());
        if (snapshot.isEmpty()) return;
        long validUntil = localDeadline();
        List<?> result = renew(snapshot);
        for (int i = 0; i < snapshot.size(); i++) {
            var lease = snapshot.get(i);
            if (result.size() == snapshot.size() && Long.valueOf(1).equals(result.get(i))) {
                lease.validUntilNanos = validUntil;
            } else {
                lease.markLost();
            }
        }
    }

    private List<?> renew(List<RedisLease> snapshot) {
        var keys = snapshot.stream().map(lease -> lease.key).toList();
        List<String> args = new ArrayList<>();
        args.add(Long.toString(settings.getLeaseMs()));
        snapshot.forEach(lease -> args.add(lease.token));
        try {
            List<?> result = redis.execute(RENEW, keys, args.toArray());
            return result == null ? List.of() : result;
        } catch (DataAccessException ex) {
            return List.of();
        }
    }

    private void cancelExpired() {
        long now = System.nanoTime();
        leases.values().stream().filter(lease -> lease.validUntilNanos - now <= 0).forEach(RedisLease::markLost);
    }

    private long localDeadline() {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(settings.getLeaseMs());
    }

    @PreDestroy
    public void stopRenewal() {
        renewal.shutdownNow();
        leases.values().forEach(RedisLease::markLost);
    }

    private static <T> DefaultRedisScript<T> script(String path, Class<T> result) {
        var script = new DefaultRedisScript<T>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(result);
        return script;
    }

    private final class RedisLease implements Lease {
        private final String provider;
        private final String key;
        private final String token;
        private final Runnable onLost;
        private final AtomicBoolean lost = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile long validUntilNanos;

        private RedisLease(String provider, String key, String token, long validUntilNanos, Runnable onLost) {
            this.provider = provider;
            this.key = key;
            this.token = token;
            this.validUntilNanos = validUntilNanos;
            this.onLost = onLost;
        }

        @Override
        public String providerId() {
            return provider;
        }

        @Override
        public boolean isUsable() {
            return !lost.get() && !closed.get() && validUntilNanos - System.nanoTime() > 0;
        }

        private void markLost() {
            if (!closed.get() && lost.compareAndSet(false, true)) {
                log.warn("Lost Redis provider permit. provider={}", provider);
                onLost.run();
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            leases.remove(token, this);
            try {
                redis.opsForZSet().remove(key, token);
            } catch (DataAccessException ex) {
                log.warn("Could not release Redis provider permit. It will expire. provider={}", provider);
            }
        }
    }
}
