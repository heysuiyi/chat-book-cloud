package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.provider.ModelProvider;
import com.putl.agentservice.client.engine.provider.ModelProviderRegistry;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.configuration.ManagedModelConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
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
public class DefaultModelTaskExecutor implements ModelTaskExecutor {

    private final ModelProviderRegistry providerRegistry;
    private final AgentModelProperties properties;
    private final ModelCatalogService catalog;
    private final ManagedModelConfiguration managed;

    public DefaultModelTaskExecutor(ModelProviderRegistry providerRegistry, AgentModelProperties properties,
                                           ModelCatalogService catalog) {
        this(providerRegistry, properties, catalog, null);
    }

    @Autowired
    public DefaultModelTaskExecutor(ModelProviderRegistry providerRegistry, AgentModelProperties properties,
                                    ModelCatalogService catalog, ManagedModelConfiguration managed) {
        this.managed = managed;
        this.providerRegistry = providerRegistry;
        this.properties = properties;
        this.catalog = catalog;
    }

    @Override
    public <T> AiInvocationResult<T> execute(ModelTask<T> task,
                                             ModelTaskContext context,
                                             Consumer<String> chunkConsumer,
                                             StreamingControl streamingControl) {
        if (chunkConsumer != null && !task.supportsStreaming()) {
            throw new IllegalArgumentException("Task does not support streaming: " + task.taskCode());
        }
        StreamingControl control = streamingControl == null ? StreamingControl.noop() : streamingControl;
        control.throwIfCancelled();
        ModelRequest request = task.createRequest(context);
        if (context.getRuntimeInstructions() != null && !context.getRuntimeInstructions().isBlank()) {
            String taskPrompt = request.getSystemPrompt() == null ? "" : request.getSystemPrompt();
            request = request.withSystemPrompt(taskPrompt + "\n\n" + context.getRuntimeInstructions());
        }
        AgentModelSelection selection = context.getModelSelection();
        String providerId = selection != null && StringUtils.hasText(selection.providerId())
                ? selection.providerId() : managed == null ? properties.defaultProviderId() : managed.defaultProvider();
        ModelProvider provider = providerRegistry.resolve(providerId);
        var snapshot = managed == null ? null : managed.provider(provider.id());
        if (snapshot != null && !snapshot.usable()) {
            throw new IllegalStateException("所选厂商已禁用或 API Key 未配置");
        }
        if (selection != null) {
            request = applySelection(provider.id(), selection, request, snapshot);
        } else if (snapshot != null) {
            var model = snapshot.settings().getModel();
            String id = switch (task.taskCode()) {
                case "article_generate" -> model.getGenerate();
                case "notebook_summarize" -> model.getNotebook();
                case "article_optimize", "article_editor_assist", "draft_edit_step", "draft_edit_review", "first_draft_section_review",
                     "draft_evidence_review", "article_summary" -> model.getOptimize();
                default -> model.getChat();
            };
            request = request.withModel(id, request.getEffort(), request.getThinkingMode(), request.getMaxOutputTokens());
        }
        AiInvocationResult<String> raw;
        if (snapshot == null) {
            raw = chunkConsumer == null ? provider.execute(request) : provider.executeStream(request, chunkConsumer, control);
        } else {
            raw = chunkConsumer == null ? provider.execute(request, snapshot.settings())
                    : provider.executeStream(request, chunkConsumer, control, snapshot.settings());
        }
        control.throwIfCancelled();
        return new AiInvocationResult<>(
                task.parseResponse(raw.getData()),
                raw.getTokenInput(),
                raw.getTokenOutput(),
                raw.getLatencyMs(),
                raw.getModel());
    }

    private ModelRequest applySelection(String provider, AgentModelSelection selection, ModelRequest request,
                                        ManagedModelConfiguration.ProviderSnapshot snapshot) {
        if (snapshot == null && !catalog.configured(provider)) throw new IllegalArgumentException("所选厂商的 API Key 未配置");
        String id = StringUtils.hasText(selection.modelId()) ? selection.modelId().strip()
                : (snapshot == null ? properties.settings(provider) : snapshot.settings()).getModel().getChat();
        ModelCatalogService.Model model = catalog.model(provider, id, snapshot == null ? 0 : snapshot.version());
        String effort = StringUtils.hasText(selection.effort()) ? selection.effort() : null;
        if (effort != null && !model.efforts().contains(effort)) {
            throw new IllegalArgumentException("该模型不支持所选思考强度");
        }
        Integer limit = request.getMaxOutputTokens();
        if (model.maxOutputTokens() != null && limit != null) limit = Math.min(limit, model.maxOutputTokens());
        return request.withModel(model.id(), effort, model.thinkingMode(), limit);
    }
}
