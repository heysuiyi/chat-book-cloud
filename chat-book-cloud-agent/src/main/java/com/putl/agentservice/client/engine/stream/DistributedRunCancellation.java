package com.putl.agentservice.client.engine.stream;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.RedisDispatchKeys;
import com.putl.agentservice.config.ModelDispatchProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static com.putl.agentservice.client.engine.dispatch.ModelDispatchException.Code.MODEL_EXECUTOR_UNAVAILABLE;

/** Persistent stop markers also cover a stop that arrives before the originating worker starts. */
@Component
public class DistributedRunCancellation implements AutoCloseable {
    public enum Kind { CHAT, DRAFT, TOOL }

    private static final Logger log = LoggerFactory.getLogger(DistributedRunCancellation.class);
    private static final Duration MARKER_TTL = Duration.ofMinutes(10);
    private static final String STOPPED = "stopped";
    private final StringRedisTemplate redis;
    private final String prefix;
    private final Map<String, AgentRunControl> watched = new ConcurrentHashMap<>();
    private final ScheduledExecutorService poller;

    public DistributedRunCancellation(StringRedisTemplate redis, ModelDispatchProperties properties) {
        this.redis = redis;
        this.prefix = RedisDispatchKeys.prefix(properties.getRedisScope()) + "cancel:";
        this.poller = Executors.newSingleThreadScheduledExecutor(work -> new Thread(work, "agent-cancellation"));
        long interval = properties.getCapacityPollMs();
        poller.scheduleWithFixedDelay(this::poll, interval, interval, TimeUnit.MILLISECONDS);
    }

    public StreamingControl.CancellationRegistration watch(Kind kind, AgentRunControl run) {
        if (run.getRequestId() == null) return () -> {};
        String key = key(kind, run.getUserId(), run.getSessionId(), run.getRequestId());
        run.watchRemoteCancellation(key);
        watched.put(key, run);
        try {
            if (STOPPED.equals(redis.opsForValue().get(key))) cancel(run);
        } catch (DataAccessException ex) {
            watched.remove(key, run);
            throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
        }
        return () -> watched.remove(key, run);
    }

    public void stop(Kind kind, String userId, Integer sessionId, String requestId) {
        if (requestId == null) return;
        String key = key(kind, userId, sessionId, requestId);
        try {
            redis.opsForValue().set(key, STOPPED, MARKER_TTL);
        } catch (DataAccessException ex) {
            throw new ModelDispatchException(MODEL_EXECUTOR_UNAVAILABLE);
        }
    }

    private void poll() {
        var keys = List.copyOf(watched.keySet());
        if (keys.isEmpty()) return;
        List<String> markers;
        try {
            markers = redis.opsForValue().multiGet(keys);
        } catch (DataAccessException ex) {
            log.debug("Cannot read Agent cancellation markers", ex);
            return;
        }
        if (markers == null || markers.size() != keys.size()) return;
        for (int i = 0; i < markers.size(); i++) {
            if (STOPPED.equals(markers.get(i))) {
                var run = watched.get(keys.get(i));
                if (run != null) cancel(run);
            }
        }
    }

    private void cancel(AgentRunControl run) {
        run.cancel("User requested stop on another Agent");
    }

    private String key(Kind kind, String userId, Integer sessionId, String requestId) {
        String identity = kind.name() + "\0" + userId + "\0" + sessionId + "\0" + requestId;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
            return prefix + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    @Override
    @PreDestroy
    public void close() {
        poller.shutdownNow();
        watched.clear();
    }
}
