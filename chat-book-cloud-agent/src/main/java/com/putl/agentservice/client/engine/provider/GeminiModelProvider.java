package com.putl.agentservice.client.engine.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.response.ModelEvent;
import com.putl.agentservice.client.engine.response.ModelStream;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.http.HttpRequest;

@Component
public class GeminiModelProvider extends HttpModelProvider {

    public GeminiModelProvider(AgentModelProperties properties, ObjectMapper json) {
        super(ModelVendor.GEMINI, properties, json);
    }

    @Override
    public boolean supportsJsonSchema() { return true; }

    @Override
    void decode(ModelRequest request, JsonNode root, ModelStream output) {
        var response = new Generation(request.getModel());
        response.append(root, output);
        response.complete(output);
    }

    @Override
    void readStream(ModelRequest request, AgentModelProperties.Provider settings,
                    BufferedReader reader, ModelStream output) throws IOException {
        var response = new Generation(request.getModel());
        StringBuilder data = new StringBuilder();
        for (String line; (line = reader.readLine()) != null;) {
            output.control().throwIfCancelled();
            if (line.startsWith("data:")) {
                if (!data.isEmpty()) data.append('\n');
                data.append(line.substring(5).stripLeading());
            } else if (line.isEmpty() && !data.isEmpty()) {
                if ("[DONE]".contentEquals(data)) break;
                response.append(events.readTree(data.toString()), output);
                data.setLength(0);
            }
        }
        if (!data.isEmpty() && !"[DONE]".contentEquals(data)) response.append(events.readTree(data.toString()), output);
        response.complete(output);
    }

    @Override
    HttpRequest call(ModelRequest request, boolean stream, AgentModelProperties.Provider snapshot) throws IOException {
        if (!StringUtils.hasText(snapshot.getApiKey())) throw new IllegalStateException("Gemini API Key 未配置");
        ObjectNode body = json.createObjectNode();
        var contents = body.putArray("contents");
        request.getMessages().forEach(message -> contents.addObject()
                .put("role", message.getRole() == ModelRequest.Role.ASSISTANT ? "model" : "user")
                .putArray("parts").addObject().put("text", message.getContent()));
        if (StringUtils.hasText(request.getSystemPrompt())) {
            body.putObject("systemInstruction").putArray("parts").addObject().put("text", request.getSystemPrompt());
        }
        if (!request.getTools().isEmpty()) {
            var declarations = body.putArray("tools").addObject().putArray("functionDeclarations");
            request.getTools().forEach(tool -> declarations.addObject().put("name", tool.name())
                    .put("description", tool.description()).set("parametersJsonSchema", json.valueToTree(tool.parameters().values())));
        }
        if (request.getMaxOutputTokens() != null || request.getTemperature() != null || request.getResponseSchema() != null) {
            ObjectNode config = body.putObject("generationConfig");
            if (request.getMaxOutputTokens() != null) config.put("maxOutputTokens", request.getMaxOutputTokens());
            if (request.getTemperature() != null) config.put("temperature", request.getTemperature());
            if (request.getResponseSchema() != null) {
                config.put("responseMimeType", "application/json").set("responseJsonSchema", request.getResponseSchema());
            }
        }
        return post(GeminiApi.generate(snapshot, request.getModel(), stream), snapshot, stream, body, null);
    }

    private static final class Generation {
        private boolean thinking;
        private String model;
        private int promptTokens;
        private int completionTokens;
        private AiInvocationResult.CacheUsage cacheUsage;
        private String finishReason;

        private Generation(String model) {
            this.model = model;
        }

        private void append(JsonNode event, ModelStream output) {
            if (event == null || !event.isObject() || event.hasNonNull("error") || event.path("candidates").size() > 1
                    || StringUtils.hasText(event.path("promptFeedback").path("blockReason").asText())) {
                throw new IllegalStateException("Gemini 未返回有效响应");
            }
            JsonNode candidate = event.path("candidates").path(0);
            if (!candidate.isMissingNode() && (this.finishReason != null || candidate.path("index").asInt(0) != 0)) {
                throw new IllegalStateException("Gemini 返回重复结果");
            }
            String finishReason = candidate.path("finishReason").asText();
            if (StringUtils.hasText(finishReason) && !"FINISH_REASON_UNSPECIFIED".equals(finishReason)) {
                if (!"STOP".equals(finishReason) && !"MAX_TOKENS".equals(finishReason)) {
                    throw new IllegalStateException("Gemini 未能完成正文生成");
                }
                this.finishReason = finishReason;
            }
            for (JsonNode part : candidate.path("content").path("parts")) {
                boolean thought = part.path("thought").asBoolean();
                if (thought != thinking) {
                    output.accept(new ModelEvent.ReasoningState(thought));
                    thinking = thought;
                }
                if (thought) continue;
                if (part.has("functionCall")) {
                    var call = part.path("functionCall");
                    var args = call.has("args") ? call.path("args") : com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
                    output.accept(new ModelEvent.ToolCall(call.path("name").asText(), args));
                }
                if (part.hasNonNull("text")) output.accept(new ModelEvent.TextDelta(part.path("text").asText()));
            }
            JsonNode usage = event.path("usageMetadata");
            promptTokens = usage.path("promptTokenCount").asInt(promptTokens);
            completionTokens = usage.path("candidatesTokenCount").asInt(completionTokens);
            if (usage.hasNonNull("cachedContentTokenCount")) {
                cacheUsage = AiInvocationResult.CacheUsage.fromJson(
                        usage.path("cachedContentTokenCount"), null);
            }
            model = event.path("modelVersion").asText(model);
        }

        private void complete(ModelStream output) {
            if (thinking) output.accept(new ModelEvent.ReasoningState(false));
            if (!"STOP".equals(finishReason)) throw new IllegalStateException("Gemini 响应未正常结束");
            output.accept(new ModelEvent.Completed(model, promptTokens, completionTokens, cacheUsage));
        }
    }
}
