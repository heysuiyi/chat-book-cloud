package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import java.util.Objects;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageDeltaUsage;
import com.anthropic.models.messages.RawContentBlockDelta;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.StopReason;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Anthropic 和 MiniMax 共用的 Messages 请求及流式响应处理。 */
abstract class MessagesModelClient implements AutoCloseable {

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

    /**
     * 执行非流式 AI 调用
     *
     * @param request 请求参数
     * @return AI 调用结果，包含响应文本、token 消耗和延迟
     */
    public AiInvocationResult<String> execute(ModelRequest request) {
        return execute(anthropicClient, requestFactory.toParams(request));
    }

    public AiInvocationResult<String> execute(ModelRequest request, AgentModelProperties.Provider snapshot) {
        MessageCreateParams params = new MessagesRequestFactory(snapshot).toParams(request);
        try (ClientLease lease = borrow(snapshot)) {
            return execute(lease.entry.client, params);
        }
    }

    public void verify(ModelRequest request, AgentModelProperties.Provider snapshot) {
        var client = newClient(snapshot);
        try {
            execute(client, new MessagesRequestFactory(snapshot).toParams(request));
        } finally {
            client.close();
        }
    }

    private AiInvocationResult<String> execute(AnthropicClient client, MessageCreateParams params) {
        Instant startedAt = Instant.now();
        Message response;
        try {
            response = client.messages().create(params);
        } catch (AnthropicServiceException ex) {
            throw providerError(ex);
        }
        int latencyMs = toInt(Duration.between(startedAt, Instant.now()).toMillis());
        return new AiInvocationResult<>(
                extractText(response),
                toInt(response.usage().inputTokens() + response.usage().cacheCreationInputTokens().orElse(0L)
                        + response.usage().cacheReadInputTokens().orElse(0L)),
                toInt(response.usage().outputTokens()),
                latencyMs,
                response.model().asString(), null, new AiInvocationResult.CacheUsage(
                        response.usage().cacheReadInputTokens().orElse(null),
                        response.usage().cacheCreationInputTokens().orElse(null)));
    }

    public AiInvocationResult<String> executeStream(ModelRequest request,
                                                    Consumer<String> chunkConsumer,
                                                    StreamingControl streamingControl) {
        return stream(anthropicClient, requestFactory.toParams(request), chunkConsumer, streamingControl);
    }

    public AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> chunkConsumer,
                                                    StreamingControl streamingControl, AgentModelProperties.Provider snapshot) {
        MessageCreateParams params = new MessagesRequestFactory(snapshot).toParams(request);
        try (ClientLease lease = borrow(snapshot)) {
            return stream(lease.entry.client, params, chunkConsumer, streamingControl);
        }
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
        return AnthropicOkHttpClient.builder().baseUrl(settings.getBaseUrl()).apiKey(settings.getApiKey())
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

    private AiInvocationResult<String> stream(AnthropicClient client, MessageCreateParams params,
                                             Consumer<String> chunkConsumer, StreamingControl streamingControl) {
        Instant startedAt = Instant.now();
        StringBuilder content = new StringBuilder();
        long tokenInput = 0;
        Long cacheCreationInput = null;
        Long cacheReadInput = null;
        AtomicInteger tokenOutput = new AtomicInteger(0);
        AtomicReference<String> model = new AtomicReference<>(params.model().asString());
        Consumer<String> safeChunkConsumer = chunkConsumer == null ? ignored -> { } : chunkConsumer;
        StreamingControl safeStreamingControl = streamingControl == null ? StreamingControl.noop() : streamingControl;
        safeStreamingControl.throwIfCancelled();
        boolean completed = false;
        try (StreamResponse<RawMessageStreamEvent> streamResponse = client.messages().createStreaming(params);
             var registration = safeStreamingControl.subscribeCancellation(streamResponse::close)) {
            var eventIterator = streamResponse.stream().iterator();
            while (eventIterator.hasNext()) {
                safeStreamingControl.throwIfCancelled();
                RawMessageStreamEvent event = eventIterator.next();
                safeStreamingControl.throwIfCancelled();
                if (event.isMessageStop()) {
                    completed = true;
                    break;
                }
                if (event.isMessageStart()) {
                    Message message = event.asMessageStart().message();
                    tokenInput = message.usage().inputTokens();
                    cacheCreationInput = message.usage().cacheCreationInputTokens().orElse(null);
                    cacheReadInput = message.usage().cacheReadInputTokens().orElse(null);
                    tokenOutput.set(toInt(message.usage().outputTokens()));
                    model.set(message.model().asString());
                    continue;
                }
                if (event.isMessageDelta()) {
                    var update = event.asMessageDelta();
                    var reason = update.delta().stopReason().orElse(null);
                    if (reason != null && !StopReason.END_TURN.equals(reason) && !StopReason.STOP_SEQUENCE.equals(reason)) {
                        throw new IllegalStateException(vendor.displayName() + " 未能完成正文生成");
                    }
                    MessageDeltaUsage usage = update.usage();
                    tokenOutput.set(toInt(usage.outputTokens()));
                    tokenInput = usage.inputTokens().orElse(tokenInput);
                    cacheCreationInput = usage.cacheCreationInputTokens().orElse(cacheCreationInput);
                    cacheReadInput = usage.cacheReadInputTokens().orElse(cacheReadInput);
                    continue;
                }
                if (!event.isContentBlockDelta()) {
                    continue;
                }
                RawContentBlockDelta delta = event.asContentBlockDelta().delta();
                if (!delta.isText()) {
                    continue;
                }
                String chunk = delta.asText().text();
                if (chunk.isEmpty()) {
                    continue;
                }
                content.append(chunk);
                safeChunkConsumer.accept(chunk);
            }
        } catch (StreamingCancelledException ex) {
            throw ex;
        } catch (AnthropicServiceException ex) {
            safeStreamingControl.throwIfCancelled();
            throw providerError(ex);
        } catch (Exception ex) {
            if (safeStreamingControl.isCancelled()) {
                throw new StreamingCancelledException();
            }
            throw ex;
        }
        safeStreamingControl.throwIfCancelled();
        if (!completed) throw new IllegalStateException(vendor.displayName() + " 响应流提前结束");
        int latencyMs = toInt(Duration.between(startedAt, Instant.now()).toMillis());
        if (!StringUtils.hasText(content.toString())) {
            throw new IllegalStateException(vendor.displayName() + " 流式响应未返回可解析的文本内容");
        }
        long totalInput = tokenInput + (cacheCreationInput == null ? 0 : cacheCreationInput)
                + (cacheReadInput == null ? 0 : cacheReadInput);
        return new AiInvocationResult<>(content.toString(), toInt(totalInput),
                tokenOutput.get(), latencyMs, model.get(), null,
                new AiInvocationResult.CacheUsage(cacheReadInput, cacheCreationInput));
    }

    private IllegalStateException providerError(AnthropicServiceException ex) {
        return new IllegalStateException(vendor.displayName() + " 请求失败（HTTP " + ex.statusCode() + "）");
    }

    /**
     * 从响应消息中提取文本内容
     *
     * @param response Anthropic 消息响应
     * @return 提取的文本内容
     */
    private String extractText(Message response) {
        String text = response.content().stream()
                .filter(ContentBlock::isText)
                .map(ContentBlock::asText)
                .map(block -> block.text().trim())
                .filter(StringUtils::hasText)
                .collect(Collectors.joining("\n"));
        if (!StringUtils.hasText(text)) {
            throw new IllegalStateException(vendor.displayName() + " 未返回可解析的文本内容");
        }
        return text;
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
