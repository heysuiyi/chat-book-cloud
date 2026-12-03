package com.putl.agentservice.client.engine;

import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/**
 * 执行一次文章任务，衔接任务策略和厂商适配器。
 * 任务负责构造请求与解析结果，适配器负责单次模型调用。
 */
@Component
public class DefaultArticleAiExecutionEngine implements ArticleAiExecutionEngine {

    private final ArticleModelProvider provider;

    public DefaultArticleAiExecutionEngine(ArticleModelProviderFactory factory, AgentModelProperties properties) {
        this.provider = factory.resolve(properties.getProvider());
    }

    @Override
    public <T> AiInvocationResult<T> execute(ArticleAiTask<T> task,
                                             ArticleAiContext context,
                                             Consumer<String> chunkConsumer,
                                             StreamingControl streamingControl) {
        if (chunkConsumer != null && !task.supportsStreaming()) {
            throw new IllegalArgumentException("Task does not support streaming: " + task.taskCode());
        }
        StreamingControl control = streamingControl == null ? StreamingControl.noop() : streamingControl;
        control.throwIfCancelled();
        ArticleAiRequest request = task.createRequest(context);
        if (context.getRuntimeInstructions() != null && !context.getRuntimeInstructions().isBlank()) {
            String taskPrompt = request.getSystemPrompt() == null ? "" : request.getSystemPrompt();
            request = request.withSystemPrompt(taskPrompt + "\n\n" + context.getRuntimeInstructions());
        }
        AiInvocationResult<String> raw = chunkConsumer == null
                ? provider.execute(request)
                : provider.executeStream(request, chunkConsumer, control);
        control.throwIfCancelled();
        return new AiInvocationResult<>(
                task.parseResponse(raw.getData()),
                raw.getTokenInput(),
                raw.getTokenOutput(),
                raw.getLatencyMs(),
                raw.getModel());
    }
}
