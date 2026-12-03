package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.provider.ArticleModelProvider;
import com.putl.agentservice.client.engine.provider.ArticleModelProviderFactory;
import com.putl.agentservice.client.engine.request.ArticleAiRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.dto.AgentModelSelection;
import org.springframework.util.StringUtils;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/**
 * 执行一次文章任务，衔接任务策略和厂商适配器。
 * 任务负责构造请求与解析结果，适配器负责单次模型调用。
 */
@Component
public class DefaultArticleAiExecutionEngine implements ArticleAiExecutionEngine {

    private final ArticleModelProviderFactory factory;
    private final AgentModelProperties properties;
    private final ModelCatalogService catalog;

    public DefaultArticleAiExecutionEngine(ArticleModelProviderFactory factory, AgentModelProperties properties,
                                           ModelCatalogService catalog) {
        this.factory = factory;
        this.properties = properties;
        this.catalog = catalog;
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
        AgentModelSelection selection = context.getModelSelection();
        String providerId = selection != null && StringUtils.hasText(selection.providerId())
                ? selection.providerId() : properties.defaultProviderId();
        ArticleModelProvider provider = factory.resolve(providerId);
        if (selection != null) {
            request = applySelection(provider.id(), selection, request);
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

    private ArticleAiRequest applySelection(String provider, AgentModelSelection selection, ArticleAiRequest request) {
        if (!catalog.configured(provider)) throw new IllegalArgumentException("所选厂商的 API Key 未配置");
        String id = StringUtils.hasText(selection.modelId()) ? selection.modelId().strip()
                : properties.settings(provider).getModel().getChat();
        ModelCatalogService.Model model = catalog.model(provider, id);
        String effort = StringUtils.hasText(selection.effort()) ? selection.effort() : null;
        if (effort != null && !model.efforts().contains(effort)) {
            throw new IllegalArgumentException("该模型不支持所选思考强度");
        }
        Integer limit = request.getMaxOutputTokens();
        if (model.maxOutputTokens() != null && limit != null) limit = Math.min(limit, model.maxOutputTokens());
        return request.withModel(model.id(), effort, model.thinkingMode(), limit);
    }
}
