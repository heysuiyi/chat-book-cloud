package com.putl.agentservice.workspace;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** 账号偏好由产品保存。只有明确切换权限的请求可以改变后续任务的选择。 */
@Service
@RequiredArgsConstructor
public class WritingPermissions {
    public static final String MANUAL = "manual";
    public static final String FULL_ACCESS = "full-access";
    private final StringRedisTemplate redis;

    public String current(String user) {
        String saved = redis.opsForValue().get(key(user));
        return saved == null ? MANUAL : validated(saved);
    }

    public void select(String user, String mode) {
        redis.opsForValue().set(key(user), validated(mode));
    }

    public String verify(String user, String requested) {
        // 旧客户端没有权限选择器，不能静默获得别处启用的完全访问。
        if (requested == null) return MANUAL;
        if (!validated(requested).equals(current(user))) {
            throw new IllegalArgumentException("账号权限已变化，请刷新权限后重新发送");
        }
        return requested;
    }

    private static String validated(String mode) {
        if (!MANUAL.equals(mode) && !FULL_ACCESS.equals(mode)) {
            throw new IllegalArgumentException("请选择有效的写作权限");
        }
        return mode;
    }

    private static String key(String user) {
        if (!StringUtils.hasText(user)) throw new IllegalArgumentException("请先登录");
        return "chatbook:writing-permissions:v1:" + user;
    }
}
