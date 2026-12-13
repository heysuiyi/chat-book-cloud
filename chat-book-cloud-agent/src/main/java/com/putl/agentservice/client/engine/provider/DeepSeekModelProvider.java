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
import java.util.Map;
import java.util.function.Consumer;

/** DeepSeek Chat Completions 适配器。推理增量只用于更新思考状态。 */
@Component
public class DeepSeekModelProvider implements ModelProvider {

    private final AgentModelProperties.Provider settings;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public DeepSeekModelProvider(AgentModelProperties properties, ObjectMapper json) {
        settings = properties.settings(ModelVendor.DEEPSEEK.id());
        this.json = json;
    }

    @Override
    public String id() {
        return ModelVendor.DEEPSEEK.id();
    }

    @Override
    public AiInvocationResult<String> execute(ModelRequest request) {
        return execute(request, settings);
    }

    @Override
    public AiInvocationResult<String> execute(ModelRequest request, AgentModelProperties.Provider snapshot) {
        Instant start = Instant.now();
        try {
            HttpResponse<String> response = http.send(call(request, false, snapshot), HttpResponse.BodyHandlers.ofString());
            requireSuccess(response.statusCode());
            JsonNode root = json.readTree(response.body());
            return result(request, root.path("choices").path(0).path("message").path("content").asText(""),
                    root.path("usage"), root.path("model").asText(request.getModel()), start);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("DeepSeek 请求中断", ex);
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("DeepSeek 请求失败", ex);
        }
    }

    @Override
    public AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> chunkConsumer,
                                                    StreamingControl control) {
        return executeStream(request, chunkConsumer, control, settings);
    }

    @Override
    public AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> chunkConsumer,
                                                    StreamingControl control, AgentModelProperties.Provider snapshot) {
        Instant start = Instant.now();
        try {
            control.throwIfCancelled();
            HttpResponse<InputStream> response = http.send(call(request, true, snapshot), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body();
                 var registration = control.subscribeCancellation(() -> close(body));
                 BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                requireSuccess(response.statusCode());
                String model = request.getModel();
                JsonNode usage = null;
                StringBuilder content = new StringBuilder();
                boolean completed = false;
                boolean reasoning = false;
                for (String line; (line = reader.readLine()) != null; ) {
                    control.throwIfCancelled();
                    if (!line.startsWith("data:")) continue;
                    String data = line.substring(5).strip();
                    if ("[DONE]".equals(data)) {
                        completed = true;
                        break;
                    }
                    if (data.isBlank()) continue;
                    JsonNode event = json.readTree(data);
                    if (event.hasNonNull("error")) throw new IllegalStateException("DeepSeek 返回流式错误");
                    model = event.path("model").asText(model);
                    if (event.hasNonNull("usage")) usage = event.path("usage");
                    JsonNode choice = event.path("choices").path(0);
                    if (choice.hasNonNull("finish_reason") && !"stop".equals(choice.path("finish_reason").asText())) {
                        throw new IllegalStateException("DeepSeek 未能完成正文生成");
                    }
                    JsonNode delta = choice.path("delta");
                    String reasoningChunk = delta.path("reasoning_content").asText("");
                    if (!reasoningChunk.isEmpty()) {
                        if (!reasoning) {
                            reasoning = true;
                            control.onReasoningState(true);
                        }
                        control.onReasoningContent(reasoningChunk);
                    }
                    String chunk = delta.path("content").asText("");
                    if (!chunk.isEmpty()) {
                        if (reasoning) {
                            control.onReasoningState(false);
                            reasoning = false;
                        }
                        content.append(chunk);
                        chunkConsumer.accept(chunk);
                    }
                }
                control.throwIfCancelled();
                if (!completed) throw new IllegalStateException("DeepSeek 响应流提前结束");
                if (reasoning) control.onReasoningState(false);
                return result(request, content.toString(), usage, model, start);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            control.throwIfCancelled();
            throw new IllegalStateException("DeepSeek 请求中断", ex);
        } catch (java.io.IOException ex) {
            control.throwIfCancelled();
            throw new IllegalStateException("DeepSeek 请求失败", ex);
        }
    }

    private HttpRequest call(ModelRequest request, boolean stream, AgentModelProperties.Provider settings) throws java.io.IOException {
        if (!StringUtils.hasText(settings.getApiKey())) throw new IllegalStateException("DEEPSEEK_API_KEY 未配置");
        List<Map<String, String>> messages = new ArrayList<>();
        if (StringUtils.hasText(request.getSystemPrompt())) {
            messages.add(Map.of("role", "system", "content", request.getSystemPrompt()));
        }
        request.getMessages().forEach(message -> messages.add(Map.of(
                "role", message.getRole() == ModelRequest.Role.ASSISTANT ? "assistant" : "user",
                "content", message.getContent())));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", request.getModel());
        body.put("messages", messages);
        body.put("max_tokens", request.getMaxOutputTokens());
        body.put("stream", stream);
        if (stream) body.put("stream_options", Map.of("include_usage", true));
        if (StringUtils.hasText(request.getEffort())) body.put("reasoning_effort", request.getEffort());
        return HttpRequest.newBuilder(endpoint(settings.getBaseUrl(), "/chat/completions"))
                .timeout(Duration.ofMillis(settings.getTimeoutMs()))
                .header("Authorization", "Bearer " + settings.getApiKey())
                .header("Content-Type", "application/json")
                .header("Accept", stream ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }

    static URI endpoint(String base, String path) {
        return URI.create(base.replaceFirst("/+$", "") + path);
    }

    private AiInvocationResult<String> result(ModelRequest request, String text, JsonNode usage,
                                              String model, Instant start) {
        if (!StringUtils.hasText(text)) throw new IllegalStateException("DeepSeek 未返回可见正文");
        return new AiInvocationResult<>(text, usage == null ? 0 : usage.path("prompt_tokens").asInt(),
                usage == null ? 0 : usage.path("completion_tokens").asInt(),
                (int) Duration.between(start, Instant.now()).toMillis(),
                StringUtils.hasText(model) ? model : request.getModel(), null,
                usage == null ? null : AiInvocationResult.CacheUsage.fromJson(
                        usage.path("prompt_cache_hit_tokens"), null));
    }

    private void requireSuccess(int status) {
        if (status < 200 || status >= 300) throw new IllegalStateException("DeepSeek 请求失败（HTTP " + status + "）");
    }

    private void close(InputStream stream) {
        try {
            stream.close();
        } catch (java.io.IOException ignored) {
            // A cancelled response may already be closed.
        }
    }
}
