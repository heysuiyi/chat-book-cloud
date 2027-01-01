package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ModelRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.client.engine.response.ModelEvent;
import com.putl.agentservice.client.engine.response.ModelStream;
import com.anthropic.client.AnthropicClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.StopReason;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.vo.AiInvocationResult;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.time.Duration;

/** Anthropic 和 MiniMax 共用的 Messages 请求及流式响应处理。 */
@RequiredArgsConstructor
abstract class MessagesModelClient implements ModelProvider {
    private final ModelVendor vendor;
    private final AnthropicClient transport;
    private final AgentModelProperties.Provider defaults;

    @Override
    public String id() { return vendor.id(); }

    @Override
    public void generate(ModelRequest request, AgentModelProperties.Provider snapshot, ModelStream output) {
        output.control().throwIfCancelled();
        var settings = snapshot == null ? defaults : snapshot;
        if (!StringUtils.hasText(settings.getApiKey())) throw new IllegalStateException("该厂商的 API Key 未配置");
        if (!StringUtils.hasText(settings.getBaseUrl())) throw new IllegalStateException("该厂商的地址未配置");
        // withOptions 共享连接池。地址、凭证、超时只属于本次请求，连接池由 Spring 统一关闭。
        var timeout = settings.getTimeoutMs();
        var client = transport.withOptions(options -> options.baseUrl(settings.getBaseUrl())
                .replaceHeaders("X-Api-Key", settings.getApiKey())
                .timeout(Duration.ofMillis(timeout == null ? 300_000 : Math.max(1000, timeout))));
        var params = MessagesRequestFactory.toParams(request);
        try {
            if (output.streaming()) stream(client, params, output);
            else decode(client.messages().create(params), output);
        } catch (AnthropicServiceException ex) {
            output.control().throwIfCancelled();
            if (ex.statusCode() == 400 || ex.statusCode() == 422) {
                UnsupportedFormatException.check(request, ex.statusCode(), ex.body().toString());
            }
            throw ModelProvider.httpError(vendor.displayName(), ex.statusCode());
        } catch (RuntimeException ex) {
            output.control().throwIfCancelled();
            throw ex;
        }
    }

    private void decode(Message message, ModelStream output) {
        for (var part : message.content()) {
            if (part.isText()) output.accept(new ModelEvent.TextDelta(part.asText().text()));
            if (part.isToolUse()) {
                var tool = part.asToolUse();
                output.accept(new ModelEvent.ToolCall(tool.name(), tool._input().convert(JsonNode.class)));
            }
        }
        var usage = message.usage();
        complete(output, message.stopReason().orElse(null), message.model().asString(), usage.inputTokens(),
                usage.outputTokens(), usage.cacheReadInputTokens().orElse(null), usage.cacheCreationInputTokens().orElse(null));
    }

    private void stream(AnthropicClient client, MessageCreateParams params, ModelStream output) {
        var control = output.control();
        long input = 0;
        long tokens = 0;
        Long creation = null;
        Long read = null;
        String model = params.model().asString();
        StopReason reason = null;
        ToolUseBlock tool = null;
        long toolIndex = -1;
        StringBuilder arguments = new StringBuilder();
        boolean thinking = false;
        control.throwIfCancelled();
        try (StreamResponse<RawMessageStreamEvent> response = client.messages().createStreaming(params);
             var registration = control.subscribeCancellation(response::close)) {
            var iterator = response.stream().iterator();
            while (iterator.hasNext()) {
                control.throwIfCancelled();
                var event = iterator.next();
                if (event.isMessageStart()) {
                    var message = event.asMessageStart().message();
                    var usage = message.usage();
                    input = usage.inputTokens();
                    tokens = usage.outputTokens();
                    creation = usage.cacheCreationInputTokens().orElse(null);
                    read = usage.cacheReadInputTokens().orElse(null);
                    model = message.model().asString();
                } else if (event.isContentBlockStart()) {
                    var start = event.asContentBlockStart();
                    if (start.contentBlock().isToolUse()) {
                        if (tool != null || output.hasCall()) throw new IllegalStateException("一次只能调用一个工具");
                        tool = start.contentBlock().asToolUse();
                        toolIndex = start.index();
                    }
                } else if (event.isContentBlockDelta()) {
                    var block = event.asContentBlockDelta();
                    var delta = block.delta();
                    if (thinking != delta.isThinking()) {
                        thinking = delta.isThinking();
                        output.accept(new ModelEvent.ReasoningState(thinking));
                    }
                    if (delta.isInputJson()) {
                        if (tool == null || block.index() != toolIndex) throw new IllegalStateException("工具参数缺少对应调用");
                        arguments.append(delta.asInputJson().partialJson());
                    } else if (delta.isText()) {
                        output.accept(new ModelEvent.TextDelta(delta.asText().text()));
                    }
                } else if (event.isContentBlockStop() && tool != null && event.asContentBlockStop().index() == toolIndex) {
                    var initial = tool._input().convert(JsonNode.class);
                    if (arguments.isEmpty()) output.accept(new ModelEvent.ToolCall(tool.name(), initial));
                    else {
                        if (!initial.isObject() || !initial.isEmpty()) throw new IllegalStateException("工具参数重复");
                        output.tool(tool.name(), arguments.toString());
                    }
                    tool = null;
                } else if (event.isMessageDelta()) {
                    var update = event.asMessageDelta();
                    var next = update.delta().stopReason().orElse(reason);
                    if (reason != null && !reason.equals(next)) throw new IllegalStateException("模型返回冲突的结束状态");
                    reason = next;
                    var usage = update.usage();
                    tokens = usage.outputTokens();
                    input = usage.inputTokens().orElse(input);
                    creation = usage.cacheCreationInputTokens().orElse(creation);
                    read = usage.cacheReadInputTokens().orElse(read);
                } else if (event.isMessageStop()) {
                    if (tool != null) throw new IllegalStateException("工具调用尚未闭合");
                    if (thinking) output.accept(new ModelEvent.ReasoningState(false));
                    complete(output, reason, model, input, tokens, read, creation);
                    return;
                }
            }
        }
        control.throwIfCancelled();
        throw new IllegalStateException(vendor.displayName() + " 响应流提前结束");
    }

    private void complete(ModelStream output, StopReason reason, String model, long input, long tokens, Long read, Long creation) {
        boolean finished = output.hasCall() ? StopReason.TOOL_USE.equals(reason)
                : StopReason.END_TURN.equals(reason) || StopReason.STOP_SEQUENCE.equals(reason);
        if (!finished) throw new IllegalStateException(vendor.displayName() + " 未能完成生成");
        long total = input + (read == null ? 0 : read) + (creation == null ? 0 : creation);
        output.accept(new ModelEvent.Completed(model, toInt(total), toInt(tokens), new AiInvocationResult.CacheUsage(read, creation)));
    }

    private int toInt(long value) {
        return (int) Math.max(0, Math.min(value, Integer.MAX_VALUE));
    }
}
