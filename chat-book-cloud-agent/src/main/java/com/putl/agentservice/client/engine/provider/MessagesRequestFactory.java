package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ModelRequest;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import org.springframework.util.StringUtils;

import java.util.Map;

/** 将选中的模型及思考能力转换为该厂商的 Messages 请求。 */
final class MessagesRequestFactory {
    private MessagesRequestFactory() {}

    static MessageCreateParams toParams(ModelRequest request) {
        MessageCreateParams.Builder builder = MessageCreateParams.builder()
                .model(request.getModel())
                .maxTokens(request.getMaxOutputTokens().longValue());
        if (StringUtils.hasText(request.getSystemPrompt())) builder.system(request.getSystemPrompt());
        request.getMessages().stream()
                .map(message -> MessageParam.builder()
                        .role(message.getRole() == ModelRequest.Role.ASSISTANT
                                ? MessageParam.Role.ASSISTANT : MessageParam.Role.USER)
                        .content(message.getContent()).build())
                .forEach(builder::addMessage);
        if (!request.getTools().isEmpty()) {
            builder.putAdditionalBodyProperty("tools", JsonValue.from(request.getTools().stream().map(tool ->
                    Map.of("name", tool.name(), "description", tool.description(), "input_schema", tool.parameters().values())).toList()));
            builder.putAdditionalBodyProperty("tool_choice", JsonValue.from(Map.of("type", "auto", "disable_parallel_tool_use", true)));
        }
        var output = new java.util.LinkedHashMap<String, Object>();
        if (request.getResponseSchema() != null) {
            output.put("format", Map.of("type", "json_schema", "schema", request.getResponseSchema()));
        }
        String effort = request.getEffort();
        if ("none".equals(effort)) {
            builder.putAdditionalBodyProperty("thinking", JsonValue.from(Map.of("type", "disabled")));
        } else if (StringUtils.hasText(effort) && "budget".equals(request.getThinkingMode())) {
            int preferred = switch (effort) {
                case "low" -> 1024;
                case "medium" -> 4096;
                default -> 8192;
            };
            int budget = Math.min(preferred, request.getMaxOutputTokens() - 1);
            if (budget < 1024) throw new IllegalArgumentException("该思考档位要求更高的输出 token 上限");
            builder.enabledThinking(budget);
        } else if (StringUtils.hasText(effort)) {
            builder.putAdditionalBodyProperty("thinking", JsonValue.from(Map.of("type", "adaptive")));
            output.put("effort", effort);
        }
        if (!output.isEmpty()) builder.putAdditionalBodyProperty("output_config", JsonValue.from(output));
        return builder.build();
    }
}
