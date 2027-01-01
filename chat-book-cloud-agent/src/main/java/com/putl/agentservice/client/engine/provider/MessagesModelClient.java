package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ModelRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.client.engine.response.ModelEvent;
import com.putl.agentservice.client.engine.response.ModelStream;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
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

import java.time.Duration;
import java.util.Objects;

/** Anthropic 和 MiniMax 共用的 Messages 请求及流式响应处理。 */
abstract class MessagesModelClient implements ModelProvider, AutoCloseable {

    private final ModelVendor vendor;
    private final AnthropicClient anthropicClient;
    private final MessagesRequestFactory requestFactory;
    private final java.util.Map<Long, ManagedClient> managedClients = new java.util.HashMap<>();

    /**
     * 构造使用指定厂商客户端的 Messages 执行器
     *
     * @param vendor 对应厂商
     * @param anthropicClient 该厂商独立的 Messages SDK 客户端
     * @param requestFactory 该厂商的凭证及请求格式转换
     */
    protected MessagesModelClient(ModelVendor vendor, AnthropicClient anthropicClient, MessagesRequestFactory requestFactory) {
        this.vendor = vendor;
        this.anthropicClient = anthropicClient;
        this.requestFactory = requestFactory;
    }

    @Override
    public void generate(ModelRequest request, AgentModelProperties.Provider snapshot, ModelStream output) {
        output.control().throwIfCancelled();
        if (snapshot == null) {
            generate(anthropicClient, requestFactory, request, output);
            return;
        }
        try (ClientLease lease = borrow(snapshot)) {
            generate(lease.entry.client, new MessagesRequestFactory(snapshot), request, output);
        }
    }

    @Override
    public void verify(ModelRequest request, AgentModelProperties.Provider snapshot) {
        var client = newClient(snapshot);
        try {
            var output = new ModelStream(request, null, StreamingControl.noop());
            generate(client, new MessagesRequestFactory(snapshot), request, output);
            output.result();
        } finally {
            client.close();
        }
    }

    private void generate(AnthropicClient client, MessagesRequestFactory factory, ModelRequest request, ModelStream output) {
        var params = factory.toParams(request);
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

    /** Reuse matching SDK clients and let in-flight calls finish before releasing replaced clients. */
    private synchronized ClientLease borrow(AgentModelProperties.Provider settings) {
        Long channelId = settings.getChannelId();
        var previous = managedClients.get(channelId);
        var current = previous;
        if (previous == null || !previous.matches(settings)) {
            Integer timeout = settings.getTimeoutMs();
            current = new ManagedClient(newClient(settings), settings.getBaseUrl(), settings.getApiKey(), timeout);
            managedClients.put(channelId, current);
            retire(previous);
        }
        current.users++;
        return new ClientLease(current);
    }

    private AnthropicClient newClient(AgentModelProperties.Provider settings) {
        Integer timeout = settings.getTimeoutMs();
        return AnthropicOkHttpClient.builder().maxRetries(0).baseUrl(settings.getBaseUrl()).apiKey(settings.getApiKey())
                .timeout(Duration.ofMillis(Math.max(1000, timeout == null ? 300000 : timeout))).build();
    }

    private void retire(ManagedClient client) {
        if (client == null) return;
        client.retired = true;
        if (client.users == 0) client.client.close();
    }

    @Override
    public synchronized void close() {
        managedClients.values().forEach(this::retire);
        managedClients.clear();
    }

    private final class ClientLease implements AutoCloseable {
        private final ManagedClient entry;
        private ClientLease(ManagedClient entry) { this.entry = entry; }

        @Override
        public void close() {
            synchronized (MessagesModelClient.this) {
                entry.users--;
                if (entry.users == 0 && entry.retired) entry.client.close();
            }
        }
    }

    private static final class ManagedClient {
        private final AnthropicClient client;
        private final String url;
        private final String key;
        private final Integer timeout;
        private int users;
        private boolean retired;

        private ManagedClient(AnthropicClient client, String url, String key, Integer timeout) {
            this.client = client;
            this.url = url;
            this.key = key;
            this.timeout = timeout;
        }

        private boolean matches(AgentModelProperties.Provider settings) {
            return Objects.equals(url, settings.getBaseUrl()) && Objects.equals(key, settings.getApiKey())
                    && Objects.equals(timeout, settings.getTimeoutMs());
        }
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

    /**
     * 将 long 类型 token 数转换为 int（安全处理溢出）
     *
     * @param value long 类型值
     * @return int 类型值
     */
    private int toInt(long value) {
        if (value <= 0) {
            return 0;
        }
        return (int) Math.min(value, Integer.MAX_VALUE);
    }
}
