package com.putl.agentservice.client.engine.provider;

import com.anthropic.client.AnthropicClient;
import com.putl.agentservice.config.ModelVendor;

/** 使用 Anthropic 凭证和端点的 Messages 适配器。 */
public class AnthropicExecutor extends MessagesExecutor implements ArticleModelProvider {

    public AnthropicExecutor(AnthropicClient client, AnthropicRequestFactory requestFactory) {
        super(ModelVendor.ANTHROPIC, client, requestFactory);
    }

    @Override
    public String id() {
        return ModelVendor.ANTHROPIC.id();
    }
}
