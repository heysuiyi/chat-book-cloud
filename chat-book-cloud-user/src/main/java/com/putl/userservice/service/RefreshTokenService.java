package com.putl.userservice.service;

import fun.amireux.chat.book.framework.redis.constant.RedisKeyConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class RefreshTokenService {
    private final StringRedisTemplate redisTemplate;

    @Value("${spring.profiles.active:local}")
    private String env;

    public void store(String jti, Integer userId, Instant expiresAt) {
        Duration ttl = Duration.between(Instant.now(), expiresAt);
        redisTemplate.opsForValue().set(RedisKeyConstants.userRefreshToken(env, jti), userId.toString(), ttl);
    }

    public Integer consume(String jti) {
        String userId = redisTemplate.opsForValue().getAndDelete(RedisKeyConstants.userRefreshToken(env, jti));
        return userId == null ? null : Integer.valueOf(userId);
    }

    public void delete(String jti) {
        redisTemplate.delete(RedisKeyConstants.userRefreshToken(env, jti));
    }
}
