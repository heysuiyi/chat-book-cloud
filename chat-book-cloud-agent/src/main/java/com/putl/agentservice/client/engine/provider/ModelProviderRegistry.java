package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.config.ModelVendor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 根据配置选择单次模型请求的适配器。适配器通过 Spring 注册，
 * 厂商协议及凭证读取留在各自实现中。
 */
@Component
public class ModelProviderRegistry {

    private final Map<String, ModelProvider> providers;

    public ModelProviderRegistry(List<ModelProvider> providers) {
        this.providers = providers.stream()
                .collect(Collectors.toUnmodifiableMap(ModelProvider::id, Function.identity()));
    }

    /**
     * 解析配置中的适配器标识。保留旧配置 codex 对 OpenAI 的映射。
     *
     * @param providerId agent.ai.provider 的值
     * @return 已注册的适配器
     * @throws IllegalArgumentException 标识为空或未注册
     */
    public ModelProvider resolve(String providerId) {
        ModelProvider provider = providers.get(ModelVendor.resolve(providerId).id());
        if (provider == null) {
            throw new IllegalArgumentException("Unsupported agent.ai.provider: " + providerId);
        }
        return provider;
    }
}
