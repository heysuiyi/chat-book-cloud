package com.putl.agentservice.client.engine.provider;

import com.anthropic.client.AnthropicClient;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;

/** 使用 Anthropic 凭证和端点的 Messages 适配器。 */
public class AnthropicModelProvider extends MessagesModelClient {

    public AnthropicModelProvider(AnthropicClient client, AgentModelProperties.Provider defaults) {
        super(ModelVendor.ANTHROPIC, client, defaults);
    }

    @Override
    public boolean supportsJsonSchema() { return true; }
}
