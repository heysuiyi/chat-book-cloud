package com.putl.agentservice.client.engine.response;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import com.putl.agentservice.client.engine.request.JsonShape;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.vo.AiInvocationResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** 每次尝试独享。文本可即时显示，工具及用量只能在完整结束后读取。 */
public final class ModelStream implements Consumer<ModelEvent> {
    private static final ObjectReader ARGUMENTS = JsonUtil.getObjectMapper().reader()
            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final long started = System.nanoTime();
    private final ModelRequest request;
    private final Consumer<String> chunks;
    private final StreamingControl control;
    private final StringBuilder text = new StringBuilder();
    private ModelEvent.ToolCall call;
    private ModelEvent.Completed completed;
    private boolean startedOutput;

    public ModelStream(ModelRequest request, Consumer<String> chunks, StreamingControl control) {
        this.request = request;
        // 旧调用方传入已有解码器以采集预览模式，新调用方直接接收可见增量。
        this.chunks = request.isConversation() && chunks != null && !(chunks instanceof ChatPreviewDecoder)
                ? new ChatPreviewDecoder(chunks) : chunks;
        this.control = control == null ? StreamingControl.noop() : control;
    }

    public StreamingControl control() { return control; }
    public boolean streaming() { return chunks != null; }
    public boolean startedOutput() { return startedOutput; }
    public boolean hasText() { return !text.isEmpty(); }
    public boolean hasCall() { return call != null; }

    public void tool(String name, String arguments) {
        try {
            accept(new ModelEvent.ToolCall(name, ARGUMENTS.readTree(arguments)));
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("工具参数必须是单个完整对象");
        }
    }

    @Override
    public void accept(ModelEvent event) {
        control.throwIfCancelled();
        if (completed != null) throw new IllegalStateException("模型完成后仍有事件");
        startedOutput = true;
        if (event instanceof ModelEvent.TextDelta delta) {
            if (delta.text().isEmpty()) return;
            text.append(delta.text());
            if (chunks != null) chunks.accept(delta.text());
        } else if (event instanceof ModelEvent.ReasoningState state) {
            control.onReasoningState(state.active());
        } else if (event instanceof ModelEvent.ReasoningDelta delta) {
            if (delta.summaryId() == null) control.onReasoningContent(delta.text());
            else control.onReasoningSummary(delta.summaryId(), delta.text());
        } else if (event instanceof ModelEvent.ToolCall tool) {
            if (call != null) throw new IllegalStateException("一轮只能请求一次工具操作");
            var spec = request.getTools().stream().filter(t -> t.name().equals(tool.name())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("本轮不可用的工具"));
            if (!JsonShape.accepts(spec.parameters(), tool.arguments())) throw new IllegalStateException("工具参数与定义不符");
            call = tool;
        } else if (event instanceof ModelEvent.Completed done) {
            completed = done;
        }
    }

    public AiInvocationResult<ModelOutput> result() {
        control.throwIfCancelled();
        if (completed == null) throw new IllegalStateException("模型响应提前结束");
        String body = text.toString();
        if (call == null && body.isBlank()) throw new IllegalStateException("模型未返回可用结果");
        if (request.getResponseSchema() != null) {
            try {
                if (!JsonShape.accepts(request.getResponseSchema(), ARGUMENTS.readTree(body))) {
                    throw new IllegalStateException("模型结果与指定结构不符");
                }
            } catch (JsonProcessingException invalid) {
                throw new IllegalStateException("模型未返回完整的 JSON 结果");
            }
        }
        var output = new ModelOutput(body, call, !request.getTools().isEmpty());
        int latency = (int) Math.min(Integer.MAX_VALUE, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return new AiInvocationResult<>(output, completed.inputTokens(), completed.outputTokens(), latency,
                completed.model(), null, completed.cache());
    }
}
