package com.putl.agentservice.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "agent.chat")
public class AgentChatProperties {

    private Integer notebookTtlMinutes = 120;

    private Long streamTimeoutMs = 60000L;

    private Integer streamExecutorCorePoolSize = 64;

    private Integer streamExecutorMaxPoolSize = 64;

    private Integer streamExecutorQueueCapacity = 0;
}
