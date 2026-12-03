package com.putl.agentservice.client.engine;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 根据配置选择单次模型请求的适配器。适配器通过 Spring 注册，
 * 厂商协议及凭证读取留在各自实现中。
 */
@Component
public class ArticleModelProviderFactory {

    private final Map<String, ArticleModelProvider> providers;

    public ArticleModelProviderFactory(List<ArticleModelProvider> providers) {
        this.providers = providers.stream()
                .collect(Collectors.toUnmodifiableMap(ArticleModelProvider::id, Function.identity()));
    }

    /**
     * 解析配置中的适配器标识。保留旧配置 codex 对 OpenAI 的映射。
     *
     * @param providerId agent.ai.provider 的值
     * @return 已注册的适配器
     * @throws IllegalArgumentException 标识为空或未注册
     */
    public ArticleModelProvider resolve(String providerId) {
        String id = providerId == null ? "" : providerId.toLowerCase(Locale.ROOT);
        ArticleModelProvider provider = providers.get("codex".equals(id) ? "openai" : id);
        if (provider == null) {
            throw new IllegalArgumentException("Unsupported agent.ai.provider: " + providerId);
        }
        return provider;
    }
}
