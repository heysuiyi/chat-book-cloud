package com.putl.agentservice.configuration;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** 可丢弃的配置缓存。只写公开目录或配置密文，Redis 不可用时由调用方回落。 */
@Component
public class ModelConfigurationCache {
    private static final String PREFIX = "chatbook:agent-config:v1:";
    private static final DefaultRedisScript<Long> VERSIONED_PUT = new DefaultRedisScript<>("""
            local current = redis.call('GET', KEYS[1])
            if current and string.sub(current, 1, 20) > ARGV[1] then return 0 end
            redis.call('SET', KEYS[1], ARGV[1] .. ':' .. ARGV[2], 'EX', ARGV[3])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    public ModelConfigurationCache(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 读取缓存负载，缓存异常等价于未命中。 */
    public Optional<String> get(String key) {
        try {
            return Optional.ofNullable(redis.opsForValue().get(PREFIX + key))
                    .filter(value -> value.length() > 21).map(value -> value.substring(21));
        } catch (org.springframework.dao.DataAccessException ex) {
            return Optional.empty();
        }
    }

    /** 原子比较版本，拒绝覆盖 Redis 中已经观察到的更新版本。 */
    public void put(String key, long version, String value, Duration ttl) {
        try {
            redis.execute(VERSIONED_PUT, List.of(PREFIX + key),
                    String.format(java.util.Locale.ROOT, "%020d", version), value, Long.toString(ttl.toSeconds()));
        } catch (org.springframework.dao.DataAccessException ex) {
            // MySQL remains authoritative and cached entries expire independently.
        }
    }
}
