package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.response.ModelStream;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.config.AgentModelProperties;

import java.util.function.Consumer;

/**
 * 单次模型请求的厂商适配契约。适配器负责凭证、请求编码及响应解码。
 * 调用方负责选择任务、解析文章数据以及处理业务写入。
 */
public interface ModelProvider {

    /** 只映射上游状态码，避免把厂商响应正文或账号信息传递给作者。 */
    static IllegalStateException httpError(String vendor, int status) {
        if (status == 402) return new ModelDispatchException(ModelDispatchException.Code.MODEL_PAYMENT_REQUIRED);
        return new IllegalStateException(vendor + " 请求失败（HTTP " + status + "）");
    }

    String id();

    /** 适配器只发渠道无关的事件，不执行任何工具。snapshot 为空时使用部署默认配置。 */
    void generate(ModelRequest request, AgentModelProperties.Provider snapshot, ModelStream events);

    default boolean supportsTools() { return true; }
    default boolean supportsJsonSchema() { return false; }

    default void verify(ModelRequest request, AgentModelProperties.Provider snapshot) {
        execute(request, snapshot);
    }

    // 保留原有纯文本调用入口。生产任务由 ModelTaskExecutor 统一消费类型化结果。
    default AiInvocationResult<String> execute(ModelRequest request) {
        return execute(request, null);
    }

    default AiInvocationResult<String> execute(ModelRequest request, AgentModelProperties.Provider snapshot) {
        return text(request, snapshot, null, StreamingControl.noop());
    }

    default AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> consumer, StreamingControl control) {
        return executeStream(request, consumer, control, null);
    }

    default AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> consumer,
                                                     StreamingControl control, AgentModelProperties.Provider snapshot) {
        return text(request, snapshot, consumer == null ? ignored -> {} : consumer, control);
    }

    private AiInvocationResult<String> text(ModelRequest request, AgentModelProperties.Provider snapshot,
                                             Consumer<String> chunks, StreamingControl control) {
        var stream = new ModelStream(request, chunks, control);
        generate(request, snapshot, stream);
        var result = stream.result();
        if (result.getData().call() != null) throw new IllegalStateException("文本调用不能携带工具");
        return new AiInvocationResult<>(result.getData().text(), result.getTokenInput(), result.getTokenOutput(),
                result.getLatencyMs(), result.getModel(), result.getContextUsage(), result.getCacheUsage());
    }
}
