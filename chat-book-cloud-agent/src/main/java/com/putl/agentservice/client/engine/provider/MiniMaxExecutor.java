package com.putl.agentservice.client.engine.provider;

import com.anthropic.client.AnthropicClient;
import com.putl.agentservice.config.ModelVendor;

/** 使用 MiniMax 独立凭证和端点的 Messages 兼容适配器。 */
public class MiniMaxExecutor extends MessagesExecutor implements ArticleModelProvider {

    public MiniMaxExecutor(AnthropicClient client, AnthropicRequestFactory requestFactory) {
        super(ModelVendor.MINIMAX, client, requestFactory);
    }

    @Override
    public String id() {
        return ModelVendor.MINIMAX.id();
    }
}
