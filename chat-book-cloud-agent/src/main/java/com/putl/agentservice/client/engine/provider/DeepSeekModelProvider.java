package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.response.ModelEvent;
import com.putl.agentservice.client.engine.response.ModelStream;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** DeepSeek Chat Completions 适配器。推理增量只用于更新思考状态。 */
@Component
public class DeepSeekModelProvider extends HttpModelProvider {

    public DeepSeekModelProvider(AgentModelProperties properties, ObjectMapper json) {
        super(ModelVendor.DEEPSEEK, properties, json);
    }

    @Override
    void decode(ModelRequest request, JsonNode root, ModelStream output) {
        var response = new Completion(request.getModel());
        response.append(root, output, "message");
        response.finish(output);
    }

    @Override
    void readStream(ModelRequest request, AgentModelProperties.Provider settings,
                    BufferedReader reader, ModelStream output) throws IOException {
        var response = new Completion(request.getModel());
        for (String line; (line = reader.readLine()) != null;) {
            output.control().throwIfCancelled();
            if (!line.startsWith("data:")) continue;
            String data = line.substring(5).strip();
            if ("[DONE]".equals(data)) {
                response.finish(output);
                return;
            }
            if (!data.isEmpty()) response.append(events.readTree(data), output, "delta");
        }
        throw new IllegalStateException("DeepSeek 响应流提前结束");
    }

    private static final class Completion {
        private String model;
        private JsonNode usage;
        private boolean reasoning;
        private String reason;
        private String callId;
        private String name;
        private final StringBuilder arguments = new StringBuilder();

        Completion(String model) { this.model = model; }

        void append(JsonNode event, ModelStream output, String field) {
            if (event.hasNonNull("error") || event.path("choices").size() > 1) {
                throw new IllegalStateException("DeepSeek 返回无效响应");
            }
            model = event.path("model").asText(model);
            if (event.hasNonNull("usage")) usage = event.path("usage");
            JsonNode choice = event.path("choices").path(0);
            if (choice.isMissingNode()) return;
            if (reason != null || choice.path("index").asInt(0) != 0) throw new IllegalStateException("DeepSeek 返回重复结果");
            var delta = choice.path(field);
            String thinking = delta.path("reasoning_content").asText("");
            if (!thinking.isEmpty() && output.streaming()) {
                if (!reasoning) output.accept(new ModelEvent.ReasoningState(true));
                reasoning = true;
                output.accept(new ModelEvent.ReasoningDelta(null, thinking));
            }
            String chunk = delta.path("content").asText("");
            if (!chunk.isEmpty() || !delta.path("tool_calls").isEmpty()) endThinking(output);
            if (!chunk.isEmpty()) output.accept(new ModelEvent.TextDelta(chunk));
            if (delta.path("tool_calls").size() > 1) throw new IllegalStateException("DeepSeek 返回多个工具调用");
            for (var part : delta.path("tool_calls")) {
                if (part.path("index").asInt(0) != 0 || !"function".equals(part.path("type").asText("function"))
                        || callId != null && part.hasNonNull("id") && !callId.equals(part.path("id").asText())) {
                    throw new IllegalStateException("DeepSeek 工具调用标识异常");
                }
                if (part.hasNonNull("id")) callId = part.path("id").asText();
                var function = part.path("function");
                if (function.hasNonNull("name")) {
                    if (name != null && !name.equals(function.path("name").asText())) throw new IllegalStateException("工具名称变化");
                    name = function.path("name").asText();
                }
                arguments.append(function.path("arguments").asText(""));
            }
            if (choice.hasNonNull("finish_reason")) reason = choice.path("finish_reason").asText();
            if (reason != null && !"stop".equals(reason) && !"tool_calls".equals(reason)) {
                throw new IllegalStateException("DeepSeek 未能完成正文生成");
            }
        }

        private void endThinking(ModelStream output) {
            if (reasoning) output.accept(new ModelEvent.ReasoningState(false));
            reasoning = false;
        }

        void finish(ModelStream output) {
            endThinking(output);
            if ("tool_calls".equals(reason)) {
                output.tool(name, arguments.toString());
            } else if (name != null || callId != null || !arguments.isEmpty()) {
                throw new IllegalStateException("DeepSeek 工具调用未完成");
            }
            output.accept(new ModelEvent.Completed(model, usage == null ? 0 : usage.path("prompt_tokens").asInt(),
                    usage == null ? 0 : usage.path("completion_tokens").asInt(), usage == null ? null :
                    AiInvocationResult.CacheUsage.fromJson(usage.path("prompt_cache_hit_tokens"), null)));
        }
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
        if (!request.getTools().isEmpty()) {
            body.put("tools", request.getTools().stream().map(tool -> Map.of("type", "function",
                    "function", Map.of("name", tool.name(), "description", tool.description(),
                            "parameters", tool.parameters()))).toList());
        }
        body.put("max_tokens", request.getMaxOutputTokens());
        body.put("stream", stream);
        if (stream) body.put("stream_options", Map.of("include_usage", true));
        if (StringUtils.hasText(request.getEffort())) body.put("reasoning_effort", request.getEffort());
        URI uri = URI.create(settings.getBaseUrl().replaceFirst("/+$", "") + "/chat/completions");
        return post(uri, settings, stream, body, settings.getApiKey());
    }

}
