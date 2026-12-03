package com.putl.agentservice.config;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.putl.agentservice.client.engine.provider.AnthropicExecutor;
import com.putl.agentservice.client.engine.provider.AnthropicRequestFactory;
import com.putl.agentservice.client.engine.provider.MiniMaxExecutor;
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
        return client(properties.settings(ModelVendor.ANTHROPIC.id()));
    }

    @Bean(destroyMethod = "close")
    public AnthropicClient miniMaxClient(AgentModelProperties properties) {
        return client(properties.settings(ModelVendor.MINIMAX.id()));
    }

    @Bean
    public AnthropicExecutor anthropicProvider(@Qualifier("anthropicClient") AnthropicClient client,
                                              AgentModelProperties properties) {
        return new AnthropicExecutor(client, new AnthropicRequestFactory(properties.settings(ModelVendor.ANTHROPIC.id())));
    }

    @Bean
    public MiniMaxExecutor miniMaxProvider(@Qualifier("miniMaxClient") AnthropicClient client,
                                             AgentModelProperties properties) {
        return new MiniMaxExecutor(client, new AnthropicRequestFactory(properties.settings(ModelVendor.MINIMAX.id())));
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
