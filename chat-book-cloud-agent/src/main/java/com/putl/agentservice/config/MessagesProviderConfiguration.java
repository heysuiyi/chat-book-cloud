package com.putl.agentservice.config;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.putl.agentservice.client.engine.provider.AnthropicModelProvider;
import com.putl.agentservice.client.engine.provider.MessagesRequestFactory;
import com.putl.agentservice.client.engine.provider.MiniMaxModelProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.time.Duration;

/** 复用 Messages SDK，为 Anthropic 和 MiniMax 分别建立认证客户端。 */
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
        return new AnthropicModelProvider(client, new MessagesRequestFactory(properties.settings(ModelVendor.ANTHROPIC.id())));
    }

    @Bean
    public MiniMaxModelProvider miniMaxProvider(@Qualifier("miniMaxClient") AnthropicClient client,
                                             AgentModelProperties properties) {
        return new MiniMaxModelProvider(client, new MessagesRequestFactory(properties.settings(ModelVendor.MINIMAX.id())));
    }

    private AnthropicClient client(AgentModelProperties.Provider settings) {
        Integer timeout = settings.getTimeoutMs();
        return AnthropicOkHttpClient.builder()
                .maxRetries(0)
                .baseUrl(settings.getBaseUrl())
                .timeout(Duration.ofMillis(Math.max(1000, timeout == null ? 300000 : timeout)))
                .apiKey(StringUtils.hasText(settings.getApiKey()) ? settings.getApiKey() : "unconfigured")
                .build();
    }
}
