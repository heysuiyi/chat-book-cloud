package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.response.ModelEvent;
import com.putl.agentservice.client.engine.response.ModelStream;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class OpenAiModelProvider extends HttpModelProvider {
    private final FormatRejections summaries = new FormatRejections();

    public OpenAiModelProvider(AgentModelProperties properties, ObjectMapper json) {
        super(ModelVendor.OPENAI, properties, json);
    }

    @Override
    public boolean supportsJsonSchema() { return true; }

    @Override
    void decode(ModelRequest request, JsonNode root, ModelStream output) {
        complete(request, root, output, new FunctionCall());
    }

    @Override
    void readStream(ModelRequest request, AgentModelProperties.Provider settings,
                    BufferedReader reader, ModelStream output) throws IOException {
        var call = new FunctionCall();
        boolean localThinking = isLocalMiniCpm(settings.getPublicModelId())
                && !"none".equals(reasoningEffort(request, settings));
        boolean thinking = false;
        for (String line; (line = reader.readLine()) != null;) {
            output.control().throwIfCancelled();
            if (!line.startsWith("data:")) continue;
            String data = line.substring(5).strip();
            if ("[DONE]".equals(data)) break;
            if (data.isEmpty()) continue;
            JsonNode event = events.readTree(data);
            String type = event.path("type").asText();
            if (thinking && endsThinking(type)) {
                output.accept(new ModelEvent.ReasoningState(false));
                thinking = false;
            }
            switch (type) {
                case "response.reasoning_text.delta" -> {
                    if (!localThinking) continue;
                    String delta = event.path("delta").asText("");
                    if (delta.isEmpty()) continue;
                    if (!thinking) output.accept(new ModelEvent.ReasoningState(true));
                    thinking = true;
                    output.accept(new ModelEvent.ReasoningDelta(null, delta));
                }
                case "response.reasoning_summary_text.delta" -> {
                    String id = event.path("item_id").asText() + ":" + event.path("summary_index").asInt();
                    output.accept(new ModelEvent.ReasoningDelta(id, event.path("delta").asText("")));
                }
                case "response.output_text.delta" -> output.accept(new ModelEvent.TextDelta(event.path("delta").asText("")));
                case "response.output_item.added", "response.output_item.done" -> {
                    var item = event.path("item");
                    if ("function_call".equals(item.path("type").asText())) {
                        call.track(event, item.path("id").asText(""), item);
                        if (type.endsWith(".done")) {
                            if (call.done != null) throw new IllegalStateException("OpenAI 工具回执重复");
                            call.done = item;
                        }
                    }
                }
                case "response.function_call_arguments.delta", "response.function_call_arguments.done" -> {
                    call.track(event, event.path("item_id").asText(""), event);
                    if (call.arguments != null) throw new IllegalStateException("OpenAI 工具参数已经结束");
                    if (event.has("delta")) call.fragments.append(event.path("delta").asText());
                    if (event.has("arguments")) call.arguments = event.path("arguments").asText();
                }
                case "response.completed" -> {
                    complete(request, event.path("response"), output, call);
                    return;
                }
                case "error", "response.failed", "response.incomplete", "response.cancelled" ->
                        throw new IllegalStateException("OpenAI 返回流式错误");
            }
        }
        throw new IllegalStateException("OpenAI Responses 响应流提前结束");
    }

    // 部分本地流省略 reasoning_text.done，正文、工具或最终回执到达时也要结束思考。
    private static boolean endsThinking(String type) {
        return switch (type) {
            case "response.reasoning_text.done", "response.output_item.done", "response.output_item.added",
                 "response.output_text.delta", "response.function_call_arguments.delta",
                 "response.function_call_arguments.done", "response.completed" -> true;
            default -> false;
        };
    }

    private void complete(ModelRequest request, JsonNode response, ModelStream output, FunctionCall call) {
        if (!response.isObject() || response.hasNonNull("error")
                || !"completed".equals(response.path("status").asText("completed"))) {
            throw new IllegalStateException("OpenAI Responses 未能完成生成");
        }
        boolean needsText = !output.hasText();
        for (var item : response.path("output")) {
            if ("function_call".equals(item.path("type").asText())) {
                call.publish(item, output);
            } else if (needsText) {
                for (var part : item.path("content")) {
                    if ("output_text".equals(part.path("type").asText())) {
                        output.accept(new ModelEvent.TextDelta(part.path("text").asText("")));
                    }
                }
            }
        }
        if (!output.hasCall() && call.done != null && !response.has("output")) call.publish(call.done, output);
        if (call.index != null && !output.hasCall()) throw new IllegalStateException("OpenAI 工具调用未完成");
        var usage = response.path("usage");
        var details = usage.path("input_tokens_details");
        var cache = AiInvocationResult.CacheUsage.fromJson(details.path("cached_tokens"), details.path("cache_write_tokens"));
        output.accept(new ModelEvent.Completed(response.path("model").asText(request.getModel()),
                usage.path("input_tokens").asInt(), usage.path("output_tokens").asInt(), cache));
    }

    /** 增量、item.done 和 response.completed 是同一调用的不同视图，只提交一次。 */
    private static final class FunctionCall {
        private Integer index;
        private String id = "";
        private String name;
        private String callId;
        private String arguments;
        private final StringBuilder fragments = new StringBuilder();
        private JsonNode done;

        void track(JsonNode event, String itemId, JsonNode item) {
            int current = event.path("output_index").asInt(0);
            if (index != null && index != current || !id.isEmpty() && !itemId.isEmpty() && !id.equals(itemId)) {
                throw new IllegalStateException("OpenAI 返回多个工具调用");
            }
            index = current;
            if (!itemId.isEmpty()) id = itemId;
            checkIdentity(item);
        }

        private void checkIdentity(JsonNode item) {
            String nextName = item.path("name").asText(name);
            String nextCallId = item.path("call_id").asText(callId);
            if (name != null && !name.equals(nextName) || callId != null && !callId.equals(nextCallId)) {
                throw new IllegalStateException("OpenAI 工具调用标识变化");
            }
            name = nextName;
            callId = nextCallId;
        }

        void publish(JsonNode item, ModelStream output) {
            checkIdentity(item);
            String args = item.path("arguments").asText("");
            if (!"completed".equals(item.path("status").asText("completed"))
                    || !id.isEmpty() && !id.equals(item.path("id").asText())
                    || !fragments.isEmpty() && !args.contentEquals(fragments)
                    || arguments != null && !args.equals(arguments)
                    || done != null && !done.path("arguments").equals(item.path("arguments"))) {
                throw new IllegalStateException("OpenAI 工具回执不完整或不一致");
            }
            output.tool(item.path("name").asText(), args);
        }
    }

    @Override
    HttpResponse<InputStream> openStream(ModelRequest request, AgentModelProperties.Provider settings,
                                         StreamingControl control) throws IOException, InterruptedException {
        String effort = reasoningEffort(request, settings);
        boolean summary = control.wantsReasoningSummary() && !"none".equals(effort)
                && !summaries.contains(settings, request);
        if (!summary) return super.openStream(request, settings, control);
        var response = sendStream(httpRequest(request, true, settings, true));
        int status = response.statusCode();
        if (status != 400 && status != 422) return response;

        try (InputStream body = response.body();
             var registration = control.subscribeCancellation(() -> closeQuietly(body))) {
            String error = new String(body.readNBytes(4096), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            UnsupportedFormatException.check(request, status, error);
            boolean rejected = error.contains("reasoning.summary") || error.contains("reasoning summar")
                    || !StringUtils.hasText(effort) && error.contains("reasoning");
            if (!rejected || !UnsupportedFormatException.rejectsParameter(error)) requireSuccess(status);
        }
        control.throwIfCancelled();
        summaries.remember(settings, request);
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
        payload.put("input", buildInput(request, settings.getPublicModelId()));
        payload.put("max_output_tokens", request.getMaxOutputTokens());

        payload.put("store", Boolean.TRUE.equals(settings.getStore()));
        payload.put("stream", stream);
        if (!request.getTools().isEmpty()) {
            payload.put("tools", request.getTools().stream().map(tool -> Map.of(
                    "type", "function", "name", tool.name(), "description", tool.description(),
                    "parameters", tool.parameters(), "strict", false)).toList());
            payload.put("parallel_tool_calls", false);
        }
        if (request.getResponseSchema() != null) {
            payload.put("text", Map.of("format", Map.of("type", "json_schema", "name", "result",
                    "schema", request.getResponseSchema(), "strict", true)));
        }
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

    // 上游 ID 可被其他渠道复用，输入格式和思考事件都按本次路由的公开模型判断。
    private static boolean isLocalMiniCpm(String publicModelId) {
        return "minicpm5-15b-a2.5b".equalsIgnoreCase(publicModelId)
                || "a2.5b".equalsIgnoreCase(publicModelId);
    }

    private List<Map<String, String>> buildInput(ModelRequest request, String publicModelId) {
        boolean localMiniCpm = isLocalMiniCpm(publicModelId);
        return request.getMessages().stream().map(message -> {
            boolean assistant = message.getRole() == ModelRequest.Role.ASSISTANT;
            if (localMiniCpm && assistant) {
                return Map.of("type", "message", "role", "assistant", "content", message.getContent());
            }
            return Map.of("role", assistant ? "assistant" : "user", "content", message.getContent());
        }).toList();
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

}
