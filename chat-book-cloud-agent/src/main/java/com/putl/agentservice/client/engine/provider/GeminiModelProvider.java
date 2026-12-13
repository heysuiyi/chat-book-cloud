package com.putl.agentservice.client.engine.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;

@Component
public class GeminiModelProvider implements ModelProvider {
    private final AgentModelProperties.Provider settings;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public GeminiModelProvider(AgentModelProperties properties, ObjectMapper json) {
        this.settings = properties.settings(id());
        this.json = json;
    }

    @Override
    public String id() {
        return ModelVendor.GEMINI.id();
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
            var output = new Generation(request.getModel());
            output.append(json.readTree(response.body()), chunk -> {});
            return output.result(start);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Gemini 请求中断");
        } catch (IOException ex) {
            throw new IllegalStateException("Gemini 请求或响应读取失败");
        }
    }

    @Override
    public AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> consumer,
                                                    StreamingControl control) {
        return executeStream(request, consumer, control, settings);
    }

    @Override
    public AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> consumer,
                                                    StreamingControl control, AgentModelProperties.Provider snapshot) {
        Instant start = Instant.now();
        try {
            control.throwIfCancelled();
            HttpResponse<InputStream> response = http.send(call(request, true, snapshot), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body();
                 var registration = control.subscribeCancellation(() -> close(body));
                 var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                requireSuccess(response.statusCode());
                var output = new Generation(request.getModel());
                readEvents(reader, output, consumer, control);
                control.throwIfCancelled();
                return output.result(start);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            control.throwIfCancelled();
            throw new IllegalStateException("Gemini 请求中断");
        } catch (IOException ex) {
            control.throwIfCancelled();
            throw new IllegalStateException("Gemini 请求或响应读取失败");
        }
    }

    private void readEvents(BufferedReader reader, Generation output, Consumer<String> consumer,
                            StreamingControl control) throws IOException {
        StringBuilder data = new StringBuilder();
        for (String line; (line = reader.readLine()) != null; ) {
            control.throwIfCancelled();
            if (line.startsWith("data:")) {
                if (!data.isEmpty()) data.append('\n');
                data.append(line.substring(5).stripLeading());
            } else if (line.isEmpty() && !data.isEmpty()) {
                if ("[DONE]".contentEquals(data)) return;
                output.append(json.readTree(data.toString()), consumer);
                if ("MAX_TOKENS".equals(output.finishReason)) {
                    throw new IllegalStateException("Gemini 流式正文超过输出上限");
                }
                data.setLength(0);
            }
        }
        if (output.finishReason == null) {
            control.throwIfCancelled();
            throw new IllegalStateException("Gemini 响应流提前结束");
        }
    }

    private HttpRequest call(ModelRequest request, boolean stream, AgentModelProperties.Provider snapshot) throws IOException {
        if (!StringUtils.hasText(snapshot.getApiKey())) throw new IllegalStateException("Gemini API Key 未配置");
        ObjectNode body = json.createObjectNode();
        var contents = body.putArray("contents");
        request.getMessages().forEach(message -> contents.addObject()
                .put("role", message.getRole() == ModelRequest.Role.ASSISTANT ? "model" : "user")
                .putArray("parts").addObject().put("text", message.getContent()));
        if (StringUtils.hasText(request.getSystemPrompt())) {
            body.putObject("systemInstruction").putArray("parts").addObject().put("text", request.getSystemPrompt());
        }
        if (request.getMaxOutputTokens() != null || request.getTemperature() != null) {
            ObjectNode config = body.putObject("generationConfig");
            if (request.getMaxOutputTokens() != null) config.put("maxOutputTokens", request.getMaxOutputTokens());
            if (request.getTemperature() != null) config.put("temperature", request.getTemperature());
        }
        return HttpRequest.newBuilder(GeminiApi.generate(snapshot, request.getModel(), stream))
                .timeout(Duration.ofMillis(snapshot.getTimeoutMs()))
                .header("Content-Type", "application/json")
                .header("Accept", stream ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }

    private void requireSuccess(int status) {
        if (status < 200 || status >= 300) throw new IllegalStateException("Gemini 请求失败（HTTP " + status + "）");
    }

    private void close(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // A cancelled response may already be closed.
        }
    }

    private static final class Generation {
        private final StringBuilder text = new StringBuilder();
        private String model;
        private int promptTokens;
        private int completionTokens;
        private AiInvocationResult.CacheUsage cacheUsage;
        private String finishReason;

        private Generation(String model) {
            this.model = model;
        }

        private void append(JsonNode event, Consumer<String> consumer) {
            if (event == null || !event.isObject() || event.hasNonNull("error")
                    || StringUtils.hasText(event.path("promptFeedback").path("blockReason").asText())) {
                throw new IllegalStateException("Gemini 未返回有效响应");
            }
            JsonNode candidate = event.path("candidates").path(0);
            String finishReason = candidate.path("finishReason").asText();
            if (StringUtils.hasText(finishReason) && !"FINISH_REASON_UNSPECIFIED".equals(finishReason)) {
                if (!"STOP".equals(finishReason) && !"MAX_TOKENS".equals(finishReason)) {
                    throw new IllegalStateException("Gemini 未能完成正文生成");
                }
                this.finishReason = finishReason;
            }
            for (JsonNode part : candidate.path("content").path("parts")) {
                String chunk = part.path("text").asText("");
                if (!part.path("thought").asBoolean() && !chunk.isEmpty()) {
                    text.append(chunk);
                    consumer.accept(chunk);
                }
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

        private AiInvocationResult<String> result(Instant start) {
            if (!StringUtils.hasText(text)) throw new IllegalStateException("Gemini 未返回可见正文");
            return new AiInvocationResult<>(text.toString(), promptTokens, completionTokens,
                    (int) Duration.between(start, Instant.now()).toMillis(), model, null, cacheUsage);
        }
    }
}
