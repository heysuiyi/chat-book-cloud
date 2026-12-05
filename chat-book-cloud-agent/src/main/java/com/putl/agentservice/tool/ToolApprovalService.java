package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class ToolApprovalService {

    private static final Duration TTL = Duration.ofMinutes(30);
    private static final DefaultRedisScript<Long> DECIDE = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('set', KEYS[1], ARGV[2], 'KEEPTTL')
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    public ToolApprovalService(StringRedisTemplate redis) {
        this.redis = redis;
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
        if (current.status() == Status.PENDING) {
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
        return approval != null && Objects.equals(approval.sessionId(), sessionId) && approval.status() != Status.DECLINED;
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

    public record Approval(String tool, Integer sessionId, int baseVersion, JsonNode arguments, Status status) {
    }

    public enum Status {
        PENDING, APPROVED, DECLINED
    }
}
