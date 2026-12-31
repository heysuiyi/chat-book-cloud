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
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** DeepSeek Chat Completions 适配器。推理增量只用于更新思考状态。 */
@Component
public class DeepSeekModelProvider extends HttpModelProvider {

    public DeepSeekModelProvider(AgentModelProperties properties, ObjectMapper json) {
        super(ModelVendor.DEEPSEEK, properties, json);
    }

    @Override
    AiInvocationResult<String> decode(ModelRequest request, JsonNode root, Instant start) {
        return result(request, root.path("choices").path(0).path("message").path("content").asText(""),
                root.path("usage"), root.path("model").asText(request.getModel()), start);
    }

    @Override
    AiInvocationResult<String> readStream(ModelRequest request, BufferedReader reader, Consumer<String> consumer,
                                          StreamingControl control, Instant start) throws IOException {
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
                consumer.accept(chunk);
            }
        }
        control.throwIfCancelled();
        if (!completed) throw new IllegalStateException("DeepSeek 响应流提前结束");
        if (reasoning) control.onReasoningState(false);
        return result(request, content.toString(), usage, model, start);
    }

    @Override
    HttpRequest call(ModelRequest request, boolean stream, AgentModelProperties.Provider settings) throws IOException {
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
        URI uri = URI.create(settings.getBaseUrl().replaceFirst("/+$", "") + "/chat/completions");
        return post(uri, settings, stream, body, settings.getApiKey());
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
}
