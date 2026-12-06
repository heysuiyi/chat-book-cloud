package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.dispatch.ModelCallScheduler;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.provider.ModelProviderRegistry;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.configuration.channel.ManagedModelDirectory;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.operations.ModelUsageMetrics;
import org.springframework.util.StringUtils;
import org.springframework.stereotype.Component;
import fun.amireux.chat.book.framework.common.context.UserContext;

import java.util.List;
import java.util.function.Consumer;

/**
 * 执行一次文章任务，衔接任务策略和厂商适配器。
 * 任务负责构造请求与解析结果，适配器负责单次模型调用。
 */
@Component
public class DefaultModelTaskExecutor implements ModelTaskExecutor {

    private final ModelProviderRegistry providerRegistry;
    private final ManagedModelDirectory directory;
    private final ModelCallScheduler scheduler;
    private final ModelUsageMetrics usage;

    public DefaultModelTaskExecutor(ModelProviderRegistry providerRegistry, ManagedModelDirectory directory,
                                    ModelCallScheduler scheduler, ModelUsageMetrics usage) {
        this.providerRegistry = providerRegistry;
        this.directory = directory;
        this.scheduler = scheduler;
        this.usage = usage;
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
        var targets = pinned == null ? directory.targets(selection, task.taskCode()) : List.of(pinned);
        var candidates = targets.stream().map(target ->
                new ModelCallScheduler.Candidate<>(target.providerId(), target.modelId(), invocation ->
                        invokeManaged(target, selection, prepared, chunkConsumer, invocation, affinity))).toList();
        return parse(task, control, invoke(candidates, automatic && pinned == null, control));
    }

    private <T> T invoke(List<ModelCallScheduler.Candidate<T>> candidates, boolean automatic, StreamingControl control) {
        if (candidates.isEmpty()) throw new ModelDispatchException(ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE);
        String owner = control.dispatchOwner();
        if (owner == null) owner = UserContext.getUserId();
        long deadline = scheduler.queueDeadline();
        List<ModelCallScheduler.Candidate<T>> remaining = candidates;
        while (!remaining.isEmpty()) {
            try {
                return scheduler.execute(remaining, automatic, owner, control, deadline);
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
            route = directory.resolveTarget(target);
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
        AiInvocationResult<String> result;
        try {
            result = chunks == null ? provider.execute(routed, route.settings())
                    : provider.executeStream(routed, chunks, control, route.settings());
        } catch (StreamingCancelledException | ModelDispatchException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new IllegalStateException("模型调用失败，请稍后重试", ex);
        }
        Integer inputTokens = result.getTokenInput();
        usage.record(target.providerId(), target.modelId(), route.channelId(), result);
        if (inputTokens != null && inputTokens > 0) {
            result.setContextUsage(new AiInvocationResult.ContextUsage(
                    StringUtils.hasText(result.getModel()) ? result.getModel() : route.upstreamModelId(),
                    inputTokens, route.metadata().contextWindowTokens()));
        }
        return result;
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

    private <T> AiInvocationResult<T> parse(ModelTask<T> task, StreamingControl control, AiInvocationResult<String> raw) {
        control.throwIfCancelled();
        T data;
        try {
            data = task.parseResponse(raw.getData());
        } catch (RuntimeException ex) {
            throw new IllegalStateException("模型返回格式异常，请重试", ex);
        }
        return new AiInvocationResult<>(
                data,
                raw.getTokenInput(),
                raw.getTokenOutput(),
                raw.getLatencyMs(),
                raw.getModel(),
                raw.getContextUsage());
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
