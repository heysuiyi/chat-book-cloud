package com.putl.agentservice.config;

import com.anthropic.backends.Backend;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.putl.agentservice.client.engine.provider.AnthropicModelProvider;
import com.putl.agentservice.client.engine.provider.MiniMaxModelProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 两种 Messages 渠道各自复用不含凭证的 SDK 连接池。 */
@Configuration
@EnableConfigurationProperties({AgentModelProperties.class, AgentChatProperties.class})
public class MessagesProviderConfiguration {

    @Bean(destroyMethod = "close")
    public AnthropicClient anthropicClient(AgentModelProperties properties) {
        return client(properties.settings(ModelVendor.ANTHROPIC.id()));
    }

    @Bean(destroyMethod = "close")
    public AnthropicClient miniMaxClient(AgentModelProperties properties) {
        return client(properties.settings(ModelVendor.MINIMAX.id()));
    }

    @Bean
    public AnthropicModelProvider anthropicProvider(@Qualifier("anthropicClient") AnthropicClient client,
                                              AgentModelProperties properties) {
        return new AnthropicModelProvider(client, properties.settings(ModelVendor.ANTHROPIC.id()));
    }

    @Bean
    public MiniMaxModelProvider miniMaxProvider(@Qualifier("miniMaxClient") AnthropicClient client,
                                             AgentModelProperties properties) {
        return new MiniMaxModelProvider(client, properties.settings(ModelVendor.MINIMAX.id()));
    }

    private AnthropicClient client(AgentModelProperties.Provider settings) {
        return AnthropicOkHttpClient.builder().maxRetries(0).backend(new Endpoint(settings.getBaseUrl()))
                .putHeader("anthropic-version", "2023-06-01").build();
    }

    // 默认 Backend 会给每次请求附加启动时的凭证。这里由渠道快照提供唯一的认证头。
    private record Endpoint(String baseUrl) implements Backend {
        @Override public void close() {}
    }
}
