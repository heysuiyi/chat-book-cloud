package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.workspace.WritingTool;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

@Service
public class ToolApprovalService {

    private static final Duration TTL = Duration.ofMinutes(30);
    private static final String RECEIPT_UNCONFIRMED = "工具操作已执行，回执暂未确认，请先核对操作结果";
    private static final DefaultRedisScript<Long> DECIDE = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('set', KEYS[1], ARGV[2], 'KEEPTTL')
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final DistributedRunCancellation cancellation;

    public ToolApprovalService(StringRedisTemplate redis, DistributedRunCancellation cancellation) {
        this.redis = redis;
        this.cancellation = cancellation;
    }

    public String request(String userId, String tool, Integer sessionId, int baseVersion, JsonNode arguments) {
        String id = UUID.randomUUID().toString();
        var approval = new Approval(tool, sessionId, baseVersion, arguments, Status.PENDING);
        redis.opsForValue().set(key(userId, id), JsonUtil.toJsonString(approval), TTL);
        return id;
    }

    public Approval decide(String userId, Integer sessionId, String id, boolean approved) {
        String key = key(userId, id);
        String saved = redis.opsForValue().get(key);
        Approval current = requireRecord(saved, sessionId);
        Status status = approved ? Status.APPROVED : Status.DECLINED;
        if (current.status() == Status.PENDING || (!approved && current.status() == Status.CONFIRM_DELETION)) {
            Approval next = new Approval(current.tool(), current.sessionId(), current.baseVersion(), current.arguments(), status);
            if (Long.valueOf(1).equals(redis.execute(DECIDE, List.of(key), saved, JsonUtil.toJsonString(next)))) {
                return next;
            }
            current = requireRecord(redis.opsForValue().get(key), sessionId);
        }
        if (current.status() != status) {
            throw new IllegalArgumentException("该工具请求已经处理");
        }
        return current;
    }

    public Approval requireApproved(String userId, Integer sessionId, String id) {
        Approval approval = requireRecord(redis.opsForValue().get(key(userId, id)), sessionId);
        if (approval.status() != Status.APPROVED) {
            throw new IllegalArgumentException("请先在创作会话中确认本次操作");
        }
        return approval;
    }

    public boolean isAvailable(String userId, Integer sessionId, String id) {
        String saved = redis.opsForValue().get(key(userId, id));
        var approval = saved == null ? null : JsonUtil.parseObject(saved, Approval.class);
        return approval != null && Objects.equals(approval.sessionId(), sessionId)
                && (approval.status() == Status.PENDING || approval.status() == Status.CONFIRM_DELETION
                || approval.status() == Status.APPROVED);
    }

    public boolean confirmDeletion(String userId, Integer sessionId, String id, boolean finalConfirmation) {
        String key = key(userId, id);
        String saved = redis.opsForValue().get(key);
        var approval = requireRecord(saved, sessionId);
        if (!WritingTool.DELETE_DRAFT.matches(approval.tool())) throw new IllegalArgumentException("授权与删除操作不一致");
        if (!finalConfirmation && approval.status() == Status.CONFIRM_DELETION) return false;
        if (finalConfirmation && approval.status() == Status.APPROVED) return true;
        Status expected = finalConfirmation ? Status.CONFIRM_DELETION : Status.PENDING;
        if (approval.status() != expected) throw new IllegalArgumentException("请按顺序完成两次删除确认");
        Status nextStatus = finalConfirmation ? Status.APPROVED : Status.CONFIRM_DELETION;
        var next = new Approval(approval.tool(), sessionId, approval.baseVersion(), approval.arguments(), nextStatus);
        if (!Long.valueOf(1).equals(redis.execute(DECIDE, List.of(key), saved, JsonUtil.toJsonString(next)))) {
            throw new IllegalArgumentException("确认状态已变化，请重试");
        }
        return finalConfirmation;
    }

    public JsonNode executeOnce(String userId, Integer sessionId, String id, Function<Approval, Object> action) {
        return executeOnce(userId, sessionId, id, (approval, control) -> action.apply(approval));
    }

    JsonNode executeOnce(String userId, Integer sessionId, String id, BiFunction<Approval, StreamingControl, Object> action) {
        String key = key(userId, id);
        String saved = redis.opsForValue().get(key);
        var approval = requireRecord(saved, sessionId);
        if (approval.status() == Status.COMPLETED) return approval.result();
        if (approval.status() != Status.APPROVED) {
            throw new IllegalArgumentException("请先确认工具请求，或等待执行完成");
        }
        // 重试会再次进入 RUNNING，执行 ID 让迟到的回执不能通过新一轮的状态比较。
        String attemptId = UUID.randomUUID().toString();
        var running = new Approval(approval.tool(), sessionId, approval.baseVersion(), approval.arguments(),
                Status.RUNNING, null, attemptId);
        String runningJson = JsonUtil.toJsonString(running);
        if (!Long.valueOf(1).equals(redis.execute(DECIDE, List.of(key), saved, runningJson))) {
            throw new IllegalArgumentException("工具请求正在处理，请稍后重试");
        }
        Object output;
        try {
            if (!WritingTool.REPAIR_FINDING.matches(approval.tool())) {
                output = action.apply(approval, StreamingControl.noop());
            } else {
                var run = new AgentRunControl(userId, sessionId, attemptId);
                try (var watched = cancellation.watch(DistributedRunCancellation.Kind.TOOL, run)) {
                    run.throwIfCancelled();
                    output = action.apply(approval, run);
                }
            }
        } catch (RuntimeException error) {
            // Redis 同步客户端等待回退时需要可用线程，清理后把中断交回调用方。
            boolean restoreInterrupt = error instanceof StreamingCancelledException && Thread.interrupted();
            try {
                redis.execute(DECIDE, List.of(key), runningJson, saved);
            } catch (RuntimeException rollbackError) {
                error.addSuppressed(rollbackError);
            } finally {
                if (restoreInterrupt) Thread.currentThread().interrupt();
            }
            throw error;
        }
        // 动作已返回。回执状态不明时，重新开放同一审批可能再次执行写操作。
        return saveReceipt(key, runningJson, running, output);
    }

    boolean stopRepair(String userId, Integer sessionId, String id) {
        var approval = read(userId, sessionId, id);
        if (!canRequestStop(approval)) return false;
        // 停止标记只属于此执行，审批回退后同一个审批 ID 可以开始新的执行。
        cancellation.stop(DistributedRunCancellation.Kind.TOOL, userId, sessionId, approval.attemptId());
        return true;
    }

    ApprovalState status(String userId, Integer sessionId, String id) {
        var approval = read(userId, sessionId, id);
        return new ApprovalState(approval.status(), canRequestStop(approval),
                approval.status() == Status.RUNNING && supportsReceiptRecovery(approval));
    }

    private boolean canRequestStop(Approval approval) {
        // RUNNING 表示已取得执行权，不能证明对应实例仍在线。
        return approval.status() == Status.RUNNING && WritingTool.REPAIR_FINDING.matches(approval.tool())
                && approval.attemptId() != null;
    }

    static boolean supportsReceiptRecovery(Approval approval) {
        String tool = approval.tool();
        return canRepeatRead(tool) || WritingTool.PRECISE_EDIT_DRAFT.matches(tool)
                || WritingTool.REPAIR_FINDING.matches(tool) || WritingTool.writesPlan(tool) || WritingTool.changesArticleStatus(tool)
                || (WritingTool.REVIEW_DRAFT.matches(tool) && approval.arguments() != null
                && approval.arguments().path("review").path("archiveForBook").asBoolean(false));
    }

    static boolean canRepeatRead(String tool) {
        // 只允许纯读取。审稿等工具可能有归档写入，不能直接重放。
        return WritingTool.READ_WRITING_PLAN.matches(tool) || WritingTool.READ_DRAFT.matches(tool);
    }

    JsonNode recoverRunningReceipt(String userId, Integer sessionId, String id, Function<Approval, Object> lookup) {
        String key = key(userId, id);
        String saved = redis.opsForValue().get(key);
        var approval = requireRecord(saved, sessionId);
        if (!supportsReceiptRecovery(approval)) {
            throw new IllegalArgumentException("该工具不支持核对执行回执");
        }
        if (approval.status() == Status.COMPLETED) return approval.result();
        if (approval.status() != Status.RUNNING) {
            throw new IllegalArgumentException("该工具请求的执行状态已变化，请重试");
        }
        // 这里未重新取得执行权。恢复动作必须只读，或由业务事务保证原执行与续做互斥且幂等。
        return saveReceipt(key, saved, approval, lookup.apply(approval));
    }

    private JsonNode saveReceipt(String key, String expected, Approval running, Object output) {
        try {
            JsonNode result = JsonUtil.getObjectMapper().valueToTree(output);
            var finished = new Approval(running.tool(), running.sessionId(), running.baseVersion(),
                    running.arguments(), Status.COMPLETED, result);
            if (Long.valueOf(1).equals(redis.execute(DECIDE, List.of(key), expected, JsonUtil.toJsonString(finished)))) {
                return result;
            }
            String saved = redis.opsForValue().get(key);
            if (saved != null) {
                var current = requireRecord(saved, running.sessionId());
                if (current.status() == Status.COMPLETED) return current.result();
            }
        } catch (RuntimeException receiptError) {
            throw new IllegalStateException(RECEIPT_UNCONFIRMED, receiptError);
        }
        throw new IllegalStateException(RECEIPT_UNCONFIRMED);
    }

    public Approval read(String userId, Integer sessionId, String id) {
        return requireRecord(redis.opsForValue().get(key(userId, id)), sessionId);
    }

    private Approval requireRecord(String saved, Integer sessionId) {
        Approval approval = saved == null ? null : JsonUtil.parseObject(saved, Approval.class);
        if (approval == null || !Objects.equals(approval.sessionId(), sessionId)) {
            throw new IllegalArgumentException("工具授权不存在、已过期或不属于当前会话");
        }
        return approval;
    }

    private String key(String userId, String id) {
        if (userId == null || id == null) {
            throw new IllegalArgumentException("缺少工具授权");
        }
        return "chatbook:tool-approval:v1:" + userId + ":" + UUID.fromString(id);
    }

    public record Approval(String tool, Integer sessionId, int baseVersion, JsonNode arguments, Status status,
                           JsonNode result, String attemptId) {
        public Approval(String tool, Integer sessionId, int baseVersion, JsonNode arguments, Status status, JsonNode result) {
            this(tool, sessionId, baseVersion, arguments, status, result, null);
        }

        public Approval(String tool, Integer sessionId, int baseVersion, JsonNode arguments, Status status) {
            this(tool, sessionId, baseVersion, arguments, status, null);
        }
    }

    public enum Status {
        PENDING, CONFIRM_DELETION, APPROVED, DECLINED, RUNNING, COMPLETED
    }

    public record ApprovalState(Status status, boolean canRequestStop, boolean canCheckReceipt) {
    }
}
