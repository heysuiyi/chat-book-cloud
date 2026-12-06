package com.putl.agentservice.operations;

import com.putl.agentservice.client.engine.dispatch.RedisDispatchKeys;
import com.putl.agentservice.config.ModelDispatchProperties;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@EnabledIfEnvironmentVariable(named = "AGENT_TEST_REDIS_PORT", matches = "[0-9]+")
class ModelUsageMetricsTest {
    @Test
    void aggregatesAcrossInstancesAndKeepsUnreportedCallsSeparate() {
        int port = Integer.parseInt(System.getenv("AGENT_TEST_REDIS_PORT"));
        var connection = new LettuceConnectionFactory("127.0.0.1", port);
        connection.afterPropertiesSet();
        try {
            var redis = new StringRedisTemplate(connection);
            var properties = new ModelDispatchProperties();
            properties.setRedisScope("usage-test-" + UUID.randomUUID());
            var first = new ModelUsageMetrics(redis, properties, Runnable::run);
            var second = new ModelUsageMetrics(redis, properties, Runnable::run);
            assertNull(first.stats(7).collectedSince());
            assertNull(first.breakdown(7, false).collectedSince());
            assertNull(first.breakdown(1, true).collectedSince());
            assertEquals(0, first.stats(7).daily().size());

            String yesterday = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1).toString();
            String prefix = RedisDispatchKeys.prefix(properties.getRedisScope()) + "usage:";
            redis.opsForValue().set(prefix + "since", yesterday);
            redis.opsForHash().put(prefix + yesterday, "calls", "2");

            IntStream.range(0, 12).parallel().forEach(call -> {
                if (call % 2 == 0) {
                    first.record("deepseek", "model:alias", 12L, new AiInvocationResult<>("", 90, 10, 0,
                            "upstream", null, new AiInvocationResult.CacheUsage(30L, 0L)));
                } else {
                    second.record("deepseek", "model:alias", 18L, new AiInvocationResult<>("", 0, null, 0, "upstream"));
                }
            });

            var result = second.stats(30);
            assertEquals(14, result.daily().stream().mapToLong(ModelUsageMetrics.Day::calls).sum());
            assertEquals(6, result.daily().stream().mapToLong(ModelUsageMetrics.Day::callsWithUsage).sum());
            assertEquals(540, result.daily().stream().mapToLong(ModelUsageMetrics.Day::inputTokens).sum());
            assertEquals(60, result.daily().stream().mapToLong(ModelUsageMetrics.Day::outputTokens).sum());
            assertEquals(result.collectedSince(), result.daily().get(0).date());
            var details = first.breakdown(30, false);
            assertEquals(yesterday, result.collectedSince());
            assertEquals(result.daily().get(1).date(), details.collectedSince());
            assertEquals(List.of(
                    new ModelUsageMetrics.RouteUsage("deepseek", "model:alias", 12L, 6, 6, 540, 60, 180, 0, 6, 6, 180, 360),
                    new ModelUsageMetrics.RouteUsage("deepseek", "model:alias", 18L, 6, 0, 0, 0, 0, 0, 0, 0, 0, 0)),
                    details.rows());
            var hourly = second.breakdown(1, true);
            assertEquals(details.rows(), hourly.rows());
            assertEquals(hourly.collectedSince(), hourly.buckets().get(0).period());
            assertEquals(12, hourly.buckets().stream().flatMap(bucket -> bucket.rows().stream())
                    .mapToLong(ModelUsageMetrics.RouteUsage::calls).sum());
        } finally {
            connection.destroy();
        }
    }
}
