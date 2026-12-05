package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.dispatch.ModelCallScheduler;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.provider.ModelProvider;
import com.putl.agentservice.client.engine.provider.ModelProviderRegistry;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.configuration.ManagedModelConfiguration;
import com.putl.agentservice.configuration.channel.ManagedModelDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.dto.AgentModelSelection;
import org.springframework.util.StringUtils;
import org.springframework.stereotype.Component;
import fun.amireux.chat.book.framework.common.context.UserContext;

import java.util.List;
import java.util.Optional;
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
    private final Optional<ManagedModelDirectory> directory;
    private final ModelCallScheduler scheduler;

    public DefaultModelTaskExecutor(ModelProviderRegistry providerRegistry, AgentModelProperties properties,
                                           ModelCatalogService catalog) {
        this(providerRegistry, properties, catalog, null);
    }

    public DefaultModelTaskExecutor(ModelProviderRegistry providerRegistry, AgentModelProperties properties,
                                    ModelCatalogService catalog, ManagedModelConfiguration managed) {
        this(providerRegistry, properties, catalog, managed, Optional.empty());
    }

    public DefaultModelTaskExecutor(ModelProviderRegistry providerRegistry, AgentModelProperties properties,
                                    ModelCatalogService catalog, ManagedModelConfiguration managed,
                                    Optional<ManagedModelDirectory> directory) {
        this(providerRegistry, properties, catalog, managed, directory, null);
    }

    @Autowired
    public DefaultModelTaskExecutor(ModelProviderRegistry providerRegistry, AgentModelProperties properties,
                                    ModelCatalogService catalog, ManagedModelConfiguration managed,
                                    Optional<ManagedModelDirectory> directory, ModelCallScheduler scheduler) {
        this.managed = managed;
        this.providerRegistry = providerRegistry;
        this.properties = properties;
        this.catalog = catalog;
        this.directory = directory;
        this.scheduler = scheduler;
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
        ModelRequest prepared = request;
        boolean automatic = selection != null && selection.automatic();
        var affinity = context.getRouteAffinity();
        ModelTarget pinned = affinity == null ? null : affinity.get();
        var targets = pinned == null ? directory.flatMap(value -> value.targets(selection, task.taskCode()))
                : Optional.of(List.of(pinned));
        if (targets.isPresent()) {
            var candidates = targets.get().stream().map(target ->
                    new ModelCallScheduler.Candidate<>(target.providerId(), target.modelId(), invocation ->
                            invokeManaged(target, selection, prepared, chunkConsumer, invocation, affinity))).toList();
            return parse(task, control, invoke(candidates, automatic && pinned == null, control));
        }
        if (automatic) throw new ModelDispatchException(ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE);

        String providerId = selection != null && StringUtils.hasText(selection.providerId())
                ? selection.providerId() : managed == null ? properties.defaultProviderId() : managed.defaultProvider();
        ModelProvider provider = providerRegistry.resolve(providerId);
        var candidate = new ModelCallScheduler.Candidate<AiInvocationResult<String>>(provider.id(),
                selection == null ? null : selection.modelId(),
                invocation -> invokeLegacy(task.taskCode(), provider, selection, prepared, chunkConsumer, invocation));
        return parse(task, control, invoke(List.of(candidate), false, control));
    }

    private <T> T invoke(List<ModelCallScheduler.Candidate<T>> candidates, boolean automatic, StreamingControl control) {
        if (candidates.isEmpty()) throw new ModelDispatchException(ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE);
        String owner = control.dispatchOwner();
        if (owner == null) owner = UserContext.getUserId();
        long deadline = scheduler == null ? 0 : scheduler.queueDeadline();
        List<ModelCallScheduler.Candidate<T>> remaining = candidates;
        while (!remaining.isEmpty()) {
            try {
                return scheduler == null ? remaining.get(0).call().apply(control)
                        : scheduler.execute(remaining, automatic, owner, control, deadline);
            } catch (RouteChanged ex) {
                if (!automatic) throw ex.failure;
                remaining = remaining.stream().filter(candidate -> !candidate.providerId().equals(ex.providerId)).toList();
            }
        }
        throw new ModelDispatchException(ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE);
    }

    private AiInvocationResult<String> invokeManaged(ModelTarget target, AgentModelSelection selection, ModelRequest request,
                                                       Consumer<String> chunks, StreamingControl control,
                                                       java.util.concurrent.atomic.AtomicReference<ModelTarget> affinity) {
        ManagedModelDirectory.ResolvedModel route;
        try {
            route = directory.orElseThrow().resolveTarget(target);
        } catch (ModelDispatchException ex) {
            if (ex.code() != ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE) throw ex;
            throw new RouteChanged(target.providerId(), ex);
        }
        var provider = providerRegistry.resolve(route.adapterCode());
        var routed = selection == null || selection.automatic()
                ? request.withModel(route.upstreamModelId(), request.getEffort(), request.getThinkingMode(), request.getMaxOutputTokens())
                : applySelectedModel(request, selection, route.metadata(), route.upstreamModelId());
        control.throwIfCancelled();
        if (affinity != null) affinity.compareAndSet(null, target);
        return chunks == null ? provider.execute(routed, route.settings())
                : provider.executeStream(routed, chunks, control, route.settings());
    }

    private static final class RouteChanged extends RuntimeException {
        private final String providerId;
        private final ModelDispatchException failure;

        private RouteChanged(String providerId, ModelDispatchException failure) {
            super(failure);
            this.providerId = providerId;
            this.failure = failure;
        }
    }

    private AiInvocationResult<String> invokeLegacy(String taskCode, ModelProvider provider, AgentModelSelection selection,
                                                      ModelRequest request, Consumer<String> chunkConsumer,
                                                      StreamingControl control) {
        if (directory.isPresent() && directory.get().targets(null, taskCode).isPresent()) {
            throw new ModelDispatchException(ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE);
        }
        var snapshot = managed == null ? null : managed.provider(provider.id());
        if (snapshot != null && !snapshot.usable()) {
            throw new IllegalStateException("所选厂商已禁用或 API Key 未配置");
        }
        if (selection != null) {
            request = applySelection(provider.id(), selection, request, snapshot);
        } else if (snapshot != null) {
            var model = snapshot.settings().getModel();
            String id = switch (taskCode) {
                case "article_generate" -> model.getGenerate();
                case "notebook_summarize" -> model.getNotebook();
                case "article_optimize", "article_editor_assist", "draft_edit_step", "draft_edit_review",
                     "draft_evidence_review", "article_summary" -> model.getOptimize();
                default -> model.getChat();
            };
            request = request.withModel(id, request.getEffort(), request.getThinkingMode(), request.getMaxOutputTokens());
        }
        control.throwIfCancelled();
        if (snapshot == null) {
            return chunkConsumer == null ? provider.execute(request) : provider.executeStream(request, chunkConsumer, control);
        }
        return chunkConsumer == null ? provider.execute(request, snapshot.settings())
                : provider.executeStream(request, chunkConsumer, control, snapshot.settings());
    }

    private <T> AiInvocationResult<T> parse(ModelTask<T> task, StreamingControl control, AiInvocationResult<String> raw) {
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
        return applySelectedModel(request, selection, model, model.id());
    }

    private ModelRequest applySelectedModel(ModelRequest request, AgentModelSelection selection,
                                            ModelCatalogService.Model model, String upstreamId) {
        String effort = StringUtils.hasText(selection.effort()) ? selection.effort() : null;
        if (effort != null && !model.efforts().contains(effort)) {
            throw new IllegalArgumentException("该模型不支持所选思考强度");
        }
        Integer limit = request.getMaxOutputTokens();
        if (model.maxOutputTokens() != null && limit != null) limit = Math.min(limit, model.maxOutputTokens());
        return request.withModel(upstreamId, effort, model.thinkingMode(), limit);
    }
}
