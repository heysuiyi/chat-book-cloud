package com.putl.agentservice.client.engine.provider;

import com.anthropic.client.AnthropicClient;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;

/** 使用 MiniMax 独立凭证和端点的 Messages 兼容适配器。 */
public class MiniMaxModelProvider extends MessagesModelClient {

    public MiniMaxModelProvider(AnthropicClient client, AgentModelProperties.Provider defaults) {
        super(ModelVendor.MINIMAX, client, defaults);
    }
}
