package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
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

@Component
public class OpenAiModelProvider extends HttpModelProvider {

    public OpenAiModelProvider(AgentModelProperties properties, ObjectMapper json) {
        super(ModelVendor.OPENAI, properties, json);
    }

    @Override
    AiInvocationResult<String> decode(ModelRequest request, JsonNode root, Instant start) {
        return result(request, extractText(root), root, start);
    }

    @Override
    AiInvocationResult<String> readStream(ModelRequest request, BufferedReader reader, Consumer<String> consumer,
                                          StreamingControl control, Instant start) throws IOException {
        StringBuilder content = new StringBuilder();
        JsonNode completed = null;
        for (String line; (line = reader.readLine()) != null; ) {
            control.throwIfCancelled();
            if (!line.startsWith("data:")) continue;
            String data = line.substring("data:".length()).trim();
            if ("[DONE]".equals(data)) break;
            if (data.isBlank()) continue;
            JsonNode event = json.readTree(data);
            String type = event.path("type").asText();
            if ("response.reasoning_summary_text.delta".equals(type)) {
                String itemId = event.path("item_id").asText() + ":" + event.path("summary_index").asInt();
                control.onReasoningSummary(itemId, event.path("delta").asText(""));
                continue;
            }
            if ("response.output_text.delta".equals(type)) {
                String delta = event.path("delta").asText("");
                if (!delta.isEmpty()) {
                    content.append(delta);
                    consumer.accept(delta);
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
        control.throwIfCancelled();
        if (completed == null) throw new IllegalStateException("OpenAI Responses 响应流提前结束");
        if (!StringUtils.hasText(content)) throw new IllegalStateException("OpenAI Responses 流式响应未返回可解析的文本内容");
        return result(request, content.toString(), completed, start);
    }

    private AiInvocationResult<String> result(ModelRequest request, String text, JsonNode response, Instant start) {
        JsonNode usage = response.path("usage");
        JsonNode details = usage.path("input_tokens_details");
        var cache = AiInvocationResult.CacheUsage.fromJson(details.path("cached_tokens"), details.path("cache_write_tokens"));
        int latency = toInt(Duration.between(start, Instant.now()).toMillis());
        return new AiInvocationResult<>(text, usage.path("input_tokens").asInt(), usage.path("output_tokens").asInt(),
                latency, response.path("model").asText(request.getModel()), null, cache);
    }

    @Override
    HttpResponse<InputStream> openStream(ModelRequest request, AgentModelProperties.Provider settings,
                                         StreamingControl control) throws IOException, InterruptedException {
        boolean summary = control.wantsReasoningSummary()
                && request.getModel().matches("(gpt-5|o[34]).*")
                && !request.getModel().matches(".*(chat|search).*")
                && !"none".equals(reasoningEffort(request, settings));
        if (!summary) return super.openStream(request, settings, control);
        var response = sendStream(httpRequest(request, true, settings, true));
        int status = response.statusCode();
        if (status != 400 && status != 403 && status != 422) return response;

        try (InputStream body = response.body();
             var registration = control.subscribeCancellation(() -> closeQuietly(body))) {
            String error = new String(body.readNBytes(4096), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            if (!error.contains("reasoning.summary") && !error.contains("reasoning summar")) {
                requireSuccess(status);
            }
        }
        control.throwIfCancelled();
        return super.openStream(request, settings, control);
    }

    @Override
    HttpRequest call(ModelRequest request, boolean stream, AgentModelProperties.Provider settings) throws IOException {
        return httpRequest(request, stream, settings, false);
    }

    private HttpRequest httpRequest(ModelRequest request, boolean stream, AgentModelProperties.Provider settings,
                                    boolean summary) throws IOException {
        if (!StringUtils.hasText(settings.getApiKey())) {
            throw new IllegalStateException("OPENAI_API_KEY 未配置，无法调用 OpenAI Responses API");
        }
        var payload = buildPayload(request, stream, settings, summary);
        return post(responsesUri(settings), settings, stream, payload, settings.getApiKey());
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
        return request.getMessages().stream().map(message -> Map.of(
                "role", message.getRole() == ModelRequest.Role.ASSISTANT ? "assistant" : "user",
                "content", message.getContent())).toList();
    }

    private String extractText(JsonNode root) {
        List<String> chunks = new ArrayList<>();
        for (JsonNode item : root.path("output")) {
            JsonNode content = item.path("content");
            if (!content.isArray()) continue;
            for (JsonNode part : content) {
                if (!"output_text".equals(part.path("type").asText())) continue;
                String text = part.path("text").asText("");
                if (StringUtils.hasText(text)) chunks.add(text.trim());
            }
        }
        String text = String.join("\n", chunks);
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

    private int toInt(long value) {
        if (value <= 0) {
            return 0;
        }
        return (int) Math.min(value, Integer.MAX_VALUE);
    }
}
