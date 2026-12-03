package com.putl.agentservice.config;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.putl.agentservice.client.engine.AnthropicExecutor;
import com.putl.agentservice.client.engine.AnthropicRequestFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.time.Duration;

/** 复用 Messages SDK，为 Anthropic 和 MiniMax 分别建立认证客户端。 */
@Configuration
@EnableConfigurationProperties({AgentModelProperties.class, AgentChatProperties.class})
public class AnthropicConfig {

    @Bean(destroyMethod = "close")
    public AnthropicClient anthropicClient(AgentModelProperties properties) {
        return client(properties.settings("anthropic"));
    }

    @Bean(destroyMethod = "close")
    public AnthropicClient miniMaxClient(AgentModelProperties properties) {
        return client(properties.settings("minimax"));
    }

    @Bean
    public AnthropicExecutor anthropicProvider(@Qualifier("anthropicClient") AnthropicClient client,
                                              AgentModelProperties properties) {
        return new AnthropicExecutor("anthropic", client, new AnthropicRequestFactory(properties.settings("anthropic")));
    }

    @Bean
    public AnthropicExecutor miniMaxProvider(@Qualifier("miniMaxClient") AnthropicClient client,
                                             AgentModelProperties properties) {
        return new AnthropicExecutor("minimax", client, new AnthropicRequestFactory(properties.settings("minimax")));
    }

    private AnthropicClient client(AgentModelProperties.Provider settings) {
        Integer timeout = settings.getTimeoutMs();
        return AnthropicOkHttpClient.builder()
                .baseUrl(settings.getBaseUrl())
                .timeout(Duration.ofMillis(Math.max(1000, timeout == null ? 300000 : timeout)))
                .apiKey(StringUtils.hasText(settings.getApiKey()) ? settings.getApiKey() : "unconfigured")
                .build();
    }
}
