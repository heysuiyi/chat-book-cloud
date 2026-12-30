package com.putl.agentservice.api;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation.Kind;
import com.putl.agentservice.client.engine.stream.StreamingControl.CancellationRegistration;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/** 同一用户、会话中的聊天和首稿互相独立。旧请求只能释放自己的登记。 */
@Component
public class ActiveStreams {
    private final ConcurrentMap<Key, Handle> active = new ConcurrentHashMap<>();
    private final Executor executor;
    private final DistributedRunCancellation cancellations;

    public ActiveStreams(@Qualifier("agentChatStreamExecutor") Executor executor, DistributedRunCancellation cancellations) {
        this.executor = executor;
        this.cancellations = cancellations;
    }

    private record Key(Kind kind, String user, Integer session) {}

    public static final class Handle extends AgentRunControl {
        private final Key key;
        private final boolean editing;
        private volatile SocketPeer recipient;
        private boolean resumed;
        private boolean finished;

        private Handle(Key key, SocketPeer peer, String requestId, boolean editing) {
            super(key.user(), key.session(), requestId);
            this.key = key;
            this.recipient = peer;
            this.editing = editing;
        }

        public SocketPeer recipient() {
            return recipient;
        }

        private synchronized boolean resume(SocketPeer peer) {
            if (finished || isCancelled()) return false;
            recipient = peer;
            resumed = true;
            return true;
        }

        /** 与重连互斥。终帧开始构建后，迟到的重连应从持久化记录恢复。 */
        public synchronized boolean finishDelivery() {
            finished = true;
            return resumed;
        }
    }

    public boolean resume(Kind kind, SocketPeer peer, Integer session, String request) {
        if (request == null || request.isBlank()) return false;
        var handle = active.get(new Key(kind, peer.userId(), session));
        return handle != null && handle.matches(request) && handle.resume(peer) && isCurrent(handle);
    }

    Handle chat(SocketPeer peer, Integer session, String request, boolean editing) {
        var key = new Key(Kind.CHAT, peer.userId(), session);
        var next = new Handle(key, peer, request, editing);
        while (true) {
            var previous = active.putIfAbsent(key, next);
            if (previous == null) return next;
            if (request != null && previous.matches(request)) return null;
            if (editing || previous.editing || !peer.equals(previous.recipient())) {
                throw new IllegalStateException("该会话正在回复，请等待当前回复结束后再试");
            }
            if (active.replace(key, previous, next)) {
                previous.cancel("Superseded by a newer chat request");
                return next;
            }
        }
    }

    public Handle draft(SocketPeer peer, Integer session, String request, boolean requireIdle) {
        var key = new Key(Kind.DRAFT, peer.userId(), session);
        var next = new Handle(key, peer, request, false);
        if (requireIdle) return active.putIfAbsent(key, next) == null ? next : null;
        var previous = active.put(key, next);
        if (previous != null) previous.cancel("Superseded by a newer draft generation request");
        return next;
    }

    public boolean isCurrent(Handle handle) {
        return active.get(handle.key) == handle;
    }

    public CancellationRegistration watch(Kind kind, AgentRunControl run) {
        return cancellations.watch(kind, run);
    }

    public boolean stop(Kind kind, String user, Integer session, String request) {
        boolean delivered = true;
        try {
            cancellations.stop(kind, user, session, request);
        } catch (ModelDispatchException unavailable) {
            delivered = false;
        }
        var key = new Key(kind, user, session);
        var handle = active.get(key);
        if (handle == null || !handle.matches(request) || !active.remove(key, handle)) return delivered;
        handle.cancel("User requested stop");
        return true;
    }

    void submit(Runnable work) {
        try {
            executor.execute(work);
        } catch (RejectedExecutionException full) {
            throw new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_FULL);
        }
    }

    public void submit(Handle handle, Runnable work, Consumer<ModelDispatchException> rejected) {
        try {
            executor.execute(() -> {
                try {
                    work.run();
                } finally {
                    active.remove(handle.key, handle);
                }
            });
        } catch (RejectedExecutionException full) {
            try {
                rejected.accept(new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_FULL));
            } finally {
                active.remove(handle.key, handle);
            }
        } catch (RuntimeException failure) {
            active.remove(handle.key, handle);
            throw failure;
        }
    }
}
