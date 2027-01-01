package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.dispatch.ModelCallScheduler;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.provider.ModelProviderRegistry;
import com.putl.agentservice.client.engine.provider.ModelFormats;
import com.putl.agentservice.client.engine.response.ModelOutput;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.RequestBudget;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.configuration.channel.ManagedModelDirectory;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.operations.ModelUsageMetrics;
import fun.amireux.chat.book.framework.common.context.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 执行一次文章任务，衔接任务策略和厂商适配器。
 * 任务负责构造请求与解析结果，适配器负责单次模型调用。
 */
@Component
@RequiredArgsConstructor
public class ModelTaskExecutor {

    private final ModelProviderRegistry providerRegistry;
    private final ManagedModelDirectory directory;
    private final ModelCallScheduler scheduler;
    private final ModelUsageMetrics usage;
    private final ModelFormats formats = new ModelFormats();

    /** 自动选择时先用可用输入空间最大的渠道预检，排队后仍需核对实际路由。 */
    public Optional<RequestBudget> budget(AgentModelSelection selection, String taskCode, Integer requested) {
        return directory.candidates(selection, taskCode).stream()
                .filter(model -> model.contextWindowTokens() != null)
                .map(model -> RequestBudget.forModel(model, requested))
                .max(Comparator.comparingInt(RequestBudget::available));
    }

    public <I, T> AiInvocationResult<T> execute(ModelTask<I, T> task, I input) {
        return execute(task, input, null, StreamingControl.noop());
    }

    public <I, T> AiInvocationResult<T> execute(ModelTask<I, T> task, I input, Consumer<String> chunkConsumer,
                                                StreamingControl streamingControl) {
        if (chunkConsumer != null && !task.supportsStreaming()) {
            throw new IllegalArgumentException("Task does not support streaming: " + task.taskCode());
        }
        StreamingControl control = streamingControl == null ? StreamingControl.noop() : streamingControl;
        control.throwIfCancelled();
        var options = input instanceof ModelTask.Options custom ? custom : ModelTask.Options.DEFAULT;
        ModelRequest prepared = task.prepare(input);
        AgentModelSelection selection = options.selection();
        boolean automatic = selection != null && selection.automatic();
        var affinity = options.affinity();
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
        while (true) {
            try {
                return scheduler.execute(remaining, automatic, owner, control, deadline);
            } catch (SkipRoute ex) {
                if (!automatic) throw ex.failure;
                remaining = remaining.stream().filter(candidate -> !candidate.providerId().equals(ex.providerId)).toList();
                if (remaining.isEmpty()) throw ex.failure;
            }
        }
    }

    private AiInvocationResult<ModelOutput> invokeManaged(ModelTarget target, AgentModelSelection selection, ModelRequest request,
                                                       Consumer<String> chunks, StreamingControl control,
                                                       AtomicReference<ModelTarget> affinity) {
        ManagedModelDirectory.ResolvedModel route;
        try {
            route = directory.resolveTarget(target);
        } catch (ModelDispatchException ex) {
            if (ex.code() != ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE) throw ex;
            throw new SkipRoute(target.providerId(), ex);
        }
        var routed = applySelectedModel(request, selection, route.metadata(), route.upstreamModelId());
        control.throwIfCancelled();
        var provider = providerRegistry.resolve(route.adapterCode());
        var budget = route.metadata().contextWindowTokens() == null ? null
                : RequestBudget.forModel(route.metadata(), routed.getMaxOutputTokens());
        var selected = formats.select(provider, route.settings(), routed, budget);
        if (budget != null && !budget.fits(selected)) {
            throw new SkipRoute(target.providerId(), new ModelDispatchException(ModelDispatchException.Code.MODEL_CONTEXT_LIMIT));
        }
        if (affinity != null) affinity.compareAndSet(null, target);
        AiInvocationResult<ModelOutput> result;
        try {
            result = formats.generate(provider, route.settings(), selected, routed, budget, chunks, control);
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

    private static final class SkipRoute extends RuntimeException {
        private final String providerId;
        private final ModelDispatchException failure;

        private SkipRoute(String providerId, ModelDispatchException failure) {
            super(failure);
            this.providerId = providerId;
            this.failure = failure;
        }
    }

    private <T> AiInvocationResult<T> parse(ModelTask<?, T> task, StreamingControl control, AiInvocationResult<ModelOutput> raw) {
        control.throwIfCancelled();
        T data;
        try {
            data = task.parseOutput(raw.getData());
        } catch (RuntimeException ex) {
            throw new IllegalStateException("模型返回格式异常，请重试", ex);
        }
        return new AiInvocationResult<>(
                data,
                raw.getTokenInput(),
                raw.getTokenOutput(),
                raw.getLatencyMs(),
                raw.getModel(),
                raw.getContextUsage(),
                raw.getCacheUsage());
    }

    private ModelRequest applySelectedModel(ModelRequest request, AgentModelSelection selection,
                                            ModelCatalogService.Model model, String upstreamId) {
        Integer limit = outputLimit(request, model);
        if (selection == null || selection.automatic()) {
            String preference = selection == null ? null : selection.effort();
            String effort = automaticEffort(preference, model.efforts());
            // 预算式思考至少需要 1024 个 token，另需给正文留出空间。
            boolean insufficientBudget = "budget".equals(model.thinkingMode()) && limit != null && limit <= 1024;
            if (effort == null || insufficientBudget) {
                return request.withModel(upstreamId, request.getEffort(), request.getThinkingMode(), limit);
            }
            return request.withModel(upstreamId, effort, model.thinkingMode(), limit);
        }
        String effort = StringUtils.hasText(selection.effort()) ? selection.effort() : null;
        if (effort != null && !model.efforts().contains(effort)) {
            throw new IllegalArgumentException("该模型不支持所选思考强度");
        }
        return request.withModel(upstreamId, effort, model.thinkingMode(), limit);
    }

    // 在调度确定实际渠道后匹配档位。能力缺失时沿用任务默认值，不影响路由和排队。
    private static String automaticEffort(String preference, List<String> supported) {
        if (!StringUtils.hasText(preference) || supported == null || supported.isEmpty()) return null;
        String extended = supported.contains("xhigh") ? "xhigh" : supported.contains("max") ? "max" : null;
        boolean shifted = extended != null && supported.contains("high") && !supported.contains("medium")
                && (supported.contains("low") || supported.contains("minimal"));
        return switch (preference) {
            case "low" -> List.of("low", "minimal", "none").stream().filter(supported::contains).findFirst().orElse(null);
            case "medium" -> shifted ? "high" : supported.contains("medium") ? "medium" : null;
            case "high" -> shifted || !supported.contains("high") ? extended : "high";
            default -> null;
        };
    }

    private Integer outputLimit(ModelRequest request, ModelCatalogService.Model model) {
        Integer limit = request.getMaxOutputTokens();
        if (model.maxOutputTokens() == null || limit == null) return limit;
        return Math.min(limit, model.maxOutputTokens());
    }
}
