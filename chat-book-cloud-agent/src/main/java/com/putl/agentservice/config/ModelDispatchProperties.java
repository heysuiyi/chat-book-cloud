package com.putl.agentservice.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Map;

@Data
@Component
@ConfigurationProperties("agent.model-dispatch")
public class ModelDispatchProperties {
    private int workers = 16;
    private int providerConcurrency = 4;
    private Map<String, Integer> providerLimits = Map.of();
    private int queueCapacity = 48;
    private int providerQueueCapacity = 16;
    private int autoQueueCapacity = 16;
    private int userQueueCapacity = 4;
    private long waitTimeoutMs = 10000;
    private String redisScope = "chatbook";
    private long leaseMs = 30000;
    private long renewalMs = 5000;
    private long capacityPollMs = 100;

    public void validate() {
        if (workers < 1 || providerConcurrency < 1 || providerLimits.values().stream().anyMatch(limit -> limit < 1)
                || queueCapacity < 0 || providerQueueCapacity < 0 || autoQueueCapacity < 0
                || userQueueCapacity < 1 || waitTimeoutMs < 1 || redisScope == null
                || !redisScope.matches("[a-zA-Z0-9_-]{1,64}") || capacityPollMs < 1 || renewalMs < 1
                || leaseMs < 3 || renewalMs > leaseMs / 3) {
            throw new IllegalArgumentException("Agent 模型调度配置无效");
        }
    }

    public int limitFor(String providerId) {
        return providerLimits.getOrDefault(providerId, providerConcurrency);
    }
}
