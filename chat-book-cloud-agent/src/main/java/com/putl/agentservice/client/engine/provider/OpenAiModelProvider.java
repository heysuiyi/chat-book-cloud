package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@Component
public class OpenAiModelProvider implements ModelProvider {

    @Override
    public String id() {
        return ModelVendor.OPENAI.id();
    }

    private final AgentModelProperties.Provider settings;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiModelProvider(AgentModelProperties properties, ObjectMapper objectMapper) {
        this.settings = properties.settings(ModelVendor.OPENAI.id());
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs(settings)))
                .build();
    }

    @Override
    public AiInvocationResult<String> execute(ModelRequest request) {
        return execute(request, settings);
    }

    @Override
    public AiInvocationResult<String> execute(ModelRequest request, AgentModelProperties.Provider snapshot) {
        Instant startedAt = Instant.now();
        try {
            HttpResponse<String> response = httpClient.send(
                    httpRequest(request, false, snapshot, false),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            ensureSuccess(response.statusCode());
            JsonNode root = objectMapper.readTree(response.body());
            int latencyMs = toInt(Duration.between(startedAt, Instant.now()).toMillis());
            return new AiInvocationResult<>(
                    extractText(root),
                    root.path("usage").path("input_tokens").asInt(0),
                    root.path("usage").path("output_tokens").asInt(0),
                    latencyMs,
                    root.path("model").asText(request.getModel()), null, cacheUsage(root.path("usage")));
        } catch (ModelDispatchException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OpenAI Responses 调用被中断", ex);
        } catch (Exception ex) {
            throw new IllegalStateException("OpenAI Responses 调用失败: " + ex.getMessage(), ex);
        }
    }

    @Override
    public AiInvocationResult<String> executeStream(ModelRequest request,
                                                    Consumer<String> chunkConsumer,
                                                    StreamingControl streamingControl) {
        return executeStream(request, chunkConsumer, streamingControl, settings);
    }

    @Override
    public AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> chunkConsumer,
                                                    StreamingControl streamingControl, AgentModelProperties.Provider snapshot) {
        Instant startedAt = Instant.now();
        StringBuilder content = new StringBuilder();
        JsonNode completed = null;
        Consumer<String> safeChunkConsumer = chunkConsumer == null ? ignored -> { } : chunkConsumer;
        StreamingControl safeStreamingControl = streamingControl == null ? StreamingControl.noop() : streamingControl;
        safeStreamingControl.throwIfCancelled();
        try {
            HttpResponse<InputStream> response = openStream(request, snapshot, safeStreamingControl);
            try (InputStream body = response.body();
                 var registration = safeStreamingControl.subscribeCancellation(() -> closeQuietly(body));
                 BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                ensureSuccess(response.statusCode());
                String line;
                while ((line = reader.readLine()) != null) {
                    safeStreamingControl.throwIfCancelled();
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring("data:".length()).trim();
                    if ("[DONE]".equals(data)) break;
                    if (!StringUtils.hasText(data)) {
                        continue;
                    }
                    JsonNode event = objectMapper.readTree(data);
                    String type = event.path("type").asText();
                    if ("response.reasoning_summary_text.delta".equals(type)) {
                        String itemId = event.path("item_id").asText() + ":" + event.path("summary_index").asInt();
                        safeStreamingControl.onReasoningSummary(itemId, event.path("delta").asText(""));
                        continue;
                    }
                    if ("response.output_text.delta".equals(type)) {
                        String delta = event.path("delta").asText("");
                        if (!delta.isEmpty()) {
                            content.append(delta);
                            safeChunkConsumer.accept(delta);
                        }
                        continue;
                    }
                    if ("response.completed".equals(type)) {
                        completed = event.path("response");
                        if (!completed.isObject() || completed.hasNonNull("error")
                                || !"completed".equals(completed.path("status").asText("completed"))) {
                            throw new IllegalStateException("OpenAI Responses 未能完成正文生成");
                        }
                        break;
                    }
                    if ("error".equals(type) || "response.failed".equals(type)
                            || "response.incomplete".equals(type) || "response.cancelled".equals(type)) {
                        throw new IllegalStateException("OpenAI 返回流式错误");
                    }
                }
            }
            safeStreamingControl.throwIfCancelled();
            if (completed == null) throw new IllegalStateException("OpenAI Responses 响应流提前结束");
            if (!StringUtils.hasText(content.toString())) {
                throw new IllegalStateException("OpenAI Responses 流式响应未返回可解析的文本内容");
            }
            int latencyMs = toInt(Duration.between(startedAt, Instant.now()).toMillis());
            JsonNode usage = completed.path("usage");
            return new AiInvocationResult<>(content.toString(), usage.path("input_tokens").asInt(),
                    usage.path("output_tokens").asInt(), latencyMs, completed.path("model").asText(request.getModel()),
                    null, cacheUsage(usage));
        } catch (StreamingCancelledException | ModelDispatchException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OpenAI Responses 流式调用被中断", ex);
        } catch (Exception ex) {
            if (safeStreamingControl.isCancelled()) {
                throw new StreamingCancelledException();
            }
            throw new IllegalStateException("OpenAI Responses 流式调用失败: " + ex.getMessage(), ex);
        }
    }

    private static AiInvocationResult.CacheUsage cacheUsage(JsonNode usage) {
        JsonNode details = usage.path("input_tokens_details");
        return AiInvocationResult.CacheUsage.fromJson(details.path("cached_tokens"), details.path("cache_write_tokens"));
    }

    private HttpResponse<InputStream> openStream(ModelRequest request, AgentModelProperties.Provider settings,
                                                 StreamingControl control) throws Exception {
        boolean summary = control.wantsReasoningSummary()
                && request.getModel().matches("(gpt-5|o[34]).*")
                && !request.getModel().matches(".*(chat|search).*")
                && !"none".equals(reasoningEffort(request, settings));
        HttpResponse<InputStream> response = httpClient.send(httpRequest(request, true, settings, summary),
                HttpResponse.BodyHandlers.ofInputStream());
        if (!summary || (response.statusCode() != 400 && response.statusCode() != 403 && response.statusCode() != 422)) {
            return response;
        }

        try (InputStream body = response.body();
             var registration = control.subscribeCancellation(() -> closeQuietly(body))) {
            String error = new String(body.readNBytes(4096), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            if (!error.contains("reasoning.summary") && !error.contains("reasoning summar")) {
                ensureSuccess(response.statusCode());
            }
        }
        control.throwIfCancelled();
        return httpClient.send(httpRequest(request, true, settings, false), HttpResponse.BodyHandlers.ofInputStream());
    }

    private HttpRequest httpRequest(ModelRequest request, boolean stream, AgentModelProperties.Provider settings,
                                    boolean summary) throws Exception {
        validateApiKeyConfigured(settings);
        URI uri = responsesUri(settings);
        String body = objectMapper.writeValueAsString(buildPayload(request, stream, settings, summary));
        return HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(timeoutMs(settings)))
                .header("Authorization", "Bearer " + settings.getApiKey())
                .header("Content-Type", "application/json")
                .header("Accept", stream ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
    }

    private Map<String, Object> buildPayload(ModelRequest request, boolean stream, AgentModelProperties.Provider settings,
                                             boolean summary) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", request.getModel());
        payload.put("instructions", request.getSystemPrompt());
        payload.put("input", buildInput(request));
        payload.put("max_output_tokens", request.getMaxOutputTokens());

        payload.put("store", Boolean.TRUE.equals(settings.getStore()));
        payload.put("stream", stream);
        if (stream) {
            payload.put("stream_options", Map.of("include_obfuscation", false));
        }
        String effort = reasoningEffort(request, settings);
        Map<String, String> reasoning = new LinkedHashMap<>();
        if (StringUtils.hasText(effort)) reasoning.put("effort", effort);
        if (summary) reasoning.put("summary", "auto");
        if (!reasoning.isEmpty()) payload.put("reasoning", reasoning);
        return payload;
    }

    private String reasoningEffort(ModelRequest request, AgentModelProperties.Provider settings) {
        return request.getThinkingMode() == null ? settings.getReasoningEffort() : request.getEffort();
    }

    private List<Map<String, String>> buildInput(ModelRequest request) {
        List<Map<String, String>> input = new ArrayList<>();
        for (ModelRequest.Message message : request.getMessages()) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("role", toCodexRole(message.getRole()));
            item.put("content", message.getContent());
            input.add(item);
        }
        return input;
    }

    private String toCodexRole(ModelRequest.Role role) {
        return role == ModelRequest.Role.ASSISTANT ? "assistant" : "user";
    }

    private String extractText(JsonNode root) {
        List<String> chunks = new ArrayList<>();
        JsonNode output = root.path("output");
        if (output.isArray()) {
            for (JsonNode outputItem : output) {
                JsonNode content = outputItem.path("content");
                if (!content.isArray()) {
                    continue;
                }
                for (JsonNode contentItem : content) {
                    if ("output_text".equals(contentItem.path("type").asText())) {
                        String text = contentItem.path("text").asText("");
                        if (StringUtils.hasText(text)) {
                            chunks.add(text.trim());
                        }
                    }
                }
            }
        }
        String text = chunks.stream().collect(Collectors.joining("\n"));
        if (!StringUtils.hasText(text)) {
            throw new IllegalStateException("OpenAI Responses 未返回可解析的文本内容");
        }
        return text;
    }

    private URI responsesUri(AgentModelProperties.Provider settings) {
        String baseUrl = settings.getBaseUrl();
        String normalized = StringUtils.hasText(baseUrl) ? baseUrl.stripTrailing() : "https://api.openai.com";
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        String path = normalized.endsWith("/v1") ? "/responses" : "/v1/responses";
        return URI.create(normalized + path);
    }

    private void validateApiKeyConfigured(AgentModelProperties.Provider settings) {
        if (!StringUtils.hasText(settings.getApiKey())) {
            throw new IllegalStateException("OPENAI_API_KEY 未配置，无法调用 OpenAI Responses API");
        }
    }

    private void ensureSuccess(int statusCode) {
        if (statusCode >= 400) {
            throw ModelProvider.httpError("OpenAI", statusCode);
        }
    }

    private void closeQuietly(InputStream body) {
        try {
            body.close();
        } catch (Exception ignored) {
        }
    }

    private long timeoutMs(AgentModelProperties.Provider settings) {
        Integer configured = settings.getTimeoutMs();
        return configured == null ? 300000L : Math.max(1L, configured);
    }

    private int toInt(long value) {
        if (value <= 0) {
            return 0;
        }
        return (int) Math.min(value, Integer.MAX_VALUE);
    }
}
