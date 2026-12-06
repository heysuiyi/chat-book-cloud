package com.putl.agentservice.operations;

import com.putl.agentservice.config.ModelDispatchProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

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
            assertEquals(0, first.stats(7).daily().size());

            IntStream.range(0, 12).parallel().forEach(call -> {
                if (call % 2 == 0) first.record(90, 10);
                else second.record(0, null);
            });

            var result = second.stats(30);
            assertEquals(12, result.daily().stream().mapToLong(ModelUsageMetrics.Day::calls).sum());
            assertEquals(6, result.daily().stream().mapToLong(ModelUsageMetrics.Day::callsWithUsage).sum());
            assertEquals(540, result.daily().stream().mapToLong(ModelUsageMetrics.Day::inputTokens).sum());
            assertEquals(60, result.daily().stream().mapToLong(ModelUsageMetrics.Day::outputTokens).sum());
            assertEquals(result.collectedSince(), result.daily().get(0).date());
        } finally {
            connection.destroy();
        }
    }
}
