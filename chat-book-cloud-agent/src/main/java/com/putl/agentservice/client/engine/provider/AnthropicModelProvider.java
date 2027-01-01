package com.putl.agentservice.client.engine.provider;

import com.anthropic.client.AnthropicClient;
import com.putl.agentservice.config.ModelVendor;

/** 使用 Anthropic 凭证和端点的 Messages 适配器。 */
public class AnthropicModelProvider extends MessagesModelClient implements ModelProvider {

    public AnthropicModelProvider(AnthropicClient client, MessagesRequestFactory requestFactory) {
        super(ModelVendor.ANTHROPIC, client, requestFactory);
    }

    @Override
    public boolean supportsJsonSchema() { return true; }

    @Override
    public String id() {
        return ModelVendor.ANTHROPIC.id();
    }
}
