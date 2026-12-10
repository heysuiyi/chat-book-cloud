package com.putl.agentservice.api.http;

import com.putl.agentservice.notebook.WritingPlanService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/agent/writing-memory")
public record WritingMemoryController(WritingPlanService plans, StringRedisTemplate redis) {
    public enum Style { CONCISE, EXAMPLES_FIRST, STEP_BY_STEP }
    public record Update(Integer sessionId, Style style) {}
    public record Memory(Style style) {}

    @GetMapping
    public ResponseEntity<CommonResult<Memory>> read(@RequestParam Integer sessionId) {
        String value = redis.opsForValue().get(key(sessionId));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(CommonResult.success(new Memory(value == null ? null : Style.valueOf(value))));
    }

    @PutMapping
    public CommonResult<Boolean> update(@RequestBody Update update) {
        if (update.style() == null) throw new IllegalArgumentException("请选择写作偏好");
        redis.opsForValue().set(key(update.sessionId()), update.style().name());
        return CommonResult.success(true);
    }

    @DeleteMapping
    public CommonResult<Boolean> delete(@RequestParam Integer sessionId) {
        redis.delete(key(sessionId));
        return CommonResult.success(true);
    }

    private String key(Integer sessionId) {
        var session = plans.requireOwnedSession(sessionId, UserContext.getUserId());
        return "chatbook:writing-memory:v1:style:" + session.getUserId();
    }
}
