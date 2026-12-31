package com.putl.agentservice.tool;

import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.DraftReviewReport;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/** 直接执行使用独立的操作号。请求号只用于防重，不能作为授权或审批凭据。 */
@Component
@RequiredArgsConstructor
class ToolReceipts {
    private final StringRedisTemplate redis;

    String claim(String user, int session, String requestId) {
        String operationId = UUID.randomUUID().toString();
        String key = "chatbook:direct-tool:v1:" + user + ":" + session + ":" + requestId;
        // 只有一项写作操作可结束本轮。即使响应丢失，也不能用同一请求再提交一次。
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, operationId, Duration.ofHours(24)))) {
            throw new IllegalStateException("该请求已提交，请先核对会话记录和稿件状态");
        }
        return operationId;
    }

    record Review(ReviewDraftRequest request, DraftReviewReport report) {}

    void saveReview(String user, int session, String operationId, Review review) {
        redis.opsForValue().set(reviewKey(user, session, operationId), JsonUtil.toJsonString(review), Duration.ofMinutes(30));
    }

    Review review(String user, int session, String operationId) {
        var data = redis.opsForValue().get(reviewKey(user, session, operationId));
        if (data == null) throw new IllegalArgumentException("审稿结果已过期或不属于当前对话");
        return JsonUtil.parseObject(data, Review.class);
    }

    private String reviewKey(String user, int session, String id) {
        return "chatbook:review-result:v1:" + user + ":" + session + ":" + UUID.fromString(id);
    }
}
