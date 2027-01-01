package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.RequestBudget;
import com.putl.agentservice.client.engine.response.ModelOutput;
import com.putl.agentservice.client.engine.response.ModelStream;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties.Provider;
import com.putl.agentservice.model.vo.AiInvocationResult;

import java.util.function.Consumer;

/** 在已锁定的实际渠道上协商协议。 */
public final class ModelFormats {
    private final FormatRejections toolRejections = new FormatRejections();
    private final FormatRejections schemaRejections = new FormatRejections();

    private FormatRejections rejections(ModelRequest request) {
        return request.getFormat().tools().isEmpty() ? schemaRejections : toolRejections;
    }

    public ModelRequest select(ModelProvider provider, Provider settings, ModelRequest request, RequestBudget budget) {
        var format = request.getFormat();
        if (format == null) return request;
        boolean tools = !format.tools().isEmpty();
        boolean supported = tools ? provider.supportsTools() : format.schema() != null && provider.supportsJsonSchema();
        if (!supported) return request;
        if (!settings.allowsFormat(request.getModel(), tools) || rejections(request).contains(settings, request)) return request;
        var nativeRequest = request.withNativeFormat();
        return budget != null && !budget.fits(nativeRequest) ? request : nativeRequest;
    }

    public AiInvocationResult<ModelOutput> generate(ModelProvider provider, Provider settings, ModelRequest selected,
                                                     ModelRequest fallback, RequestBudget budget,
                                                     Consumer<String> chunks, StreamingControl control) {
        var stream = new ModelStream(selected, chunks, control);
        try {
            provider.generate(selected, settings, stream);
        } catch (UnsupportedFormatException rejected) {
            control.throwIfCancelled();
            if (!selected.isNativeFormat() || stream.startedOutput()) throw rejected;
            rejections(selected).remember(settings, selected);
            if (budget != null && !budget.fits(fallback)) {
                throw new ModelDispatchException(ModelDispatchException.Code.MODEL_CONTEXT_LIMIT);
            }
            // 只允许请求阶段的明确拒绝。保持原渠道、凭证、调度许可和取消信号，不递归重试。
            stream = new ModelStream(fallback, chunks, control);
            provider.generate(fallback, settings, stream);
        }
        return stream.result();
    }
}
