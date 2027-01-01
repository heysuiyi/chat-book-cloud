package com.putl.agentservice.client.engine.request;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.experimental.Accessors;
import online.putl.harness.runtime.tool.Tool;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 单次文本模型调用的只读请求。模型标识由任务配置提供，
 * 系统提示词与按顺序发送的消息由任务构造。厂商适配器负责把这些字段编码为实际 API 请求。
 */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class ModelRequest {
    private final String model;
    private final String effort;
    private final String thinkingMode;
    private final Integer maxOutputTokens;
    private final Double temperature;
    private final String systemPrompt;
    private final List<Message> messages;
    @JsonIgnore private final Format format;
    @JsonIgnore private final boolean nativeFormat;

    /** 预算只统计当前实际发送的格式。准备阶段使用兼容文本，路由选定后再决定是否切换。 */
    public record Format(List<Tool.Spec> tools, String fallback, JsonNode schema) {
        public Format {
            tools = List.copyOf(tools);
        }
    }

    public String getSystemPrompt() {
        if (nativeFormat || format == null || format.fallback() == null || format.fallback().isEmpty()) return systemPrompt;
        return systemPrompt + "\n" + format.fallback();
    }

    @JsonIgnore
    public List<Tool.Spec> getTools() {
        return nativeFormat ? format.tools() : List.of();
    }

    /** JsonObject 不会直接序列化其内容。让窗口估算与实际发送使用同一份完整参数定义。 */
    @JsonGetter("tools")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<Map<String, Object>> toolDefinitions() {
        return getTools().stream().map(tool -> Map.<String, Object>of("name", tool.name(),
                "description", tool.description(), "parameters", tool.parameters().values())).toList();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public JsonNode getResponseSchema() {
        return nativeFormat ? format.schema() : null;
    }

    @JsonIgnore
    public boolean isConversation() { return format != null && format.fallback() != null; }

    public ModelRequest withNativeFormat() {
        if (format == null || nativeFormat) return this;
        return new ModelRequest(model, effort, thinkingMode, maxOutputTokens, temperature, systemPrompt, messages, format, true);
    }

    public ModelRequest withInstructions(String instructions) {
        if (instructions == null || instructions.isBlank()) return this;
        String prompt = systemPrompt == null || systemPrompt.isBlank()
                ? instructions : systemPrompt + "\n\n" + instructions;
        return new ModelRequest(model, effort, thinkingMode, maxOutputTokens, temperature, prompt, messages, format, nativeFormat);
    }

    /**
     * 复制请求并应用已验证的模型及思考档位。提示词和消息保持原顺序。
     */
    public ModelRequest withModel(String model, String effort, String thinkingMode, Integer outputLimit) {
        return new ModelRequest(model, effort, thinkingMode, outputLimit, temperature, systemPrompt, messages, format, nativeFormat);
    }

    public static Builder builder() {
        return new Builder();
    }

    @Getter
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Message {
        private final Role role;
        private final String content;

        public static Message of(Role role, String content) {
            return new Message(role == null ? Role.USER : role, Objects.toString(content, ""));
        }
    }

    public enum Role { USER, ASSISTANT }

    @Accessors(fluent = true, chain = true)
    public static class Builder {
        @Setter private String model;
        @Setter private Integer maxOutputTokens;
        @Setter private Double temperature;
        @Setter private String systemPrompt;
        private String effort;
        private String thinkingMode;
        private final List<Message> messages = new ArrayList<>();
        private Format format;

        public Builder tools(List<Tool.Spec> tools, String fallback) {
            format = new Format(tools, tools.isEmpty() ? "" : fallback, null);
            return this;
        }

        public Builder schema(JsonNode schema) {
            format = new Format(List.of(), null, schema);
            return this;
        }

        public Builder effort(String effort, String thinkingMode) {
            this.effort = effort;
            this.thinkingMode = thinkingMode;
            return this;
        }

        public Builder addMessage(Role role, String content) {
            return addMessage(Message.of(role, content));
        }

        public Builder addMessage(Message message) {
            if (message != null) messages.add(message);
            return this;
        }

        public Builder addMessages(List<Message> messages) {
            if (messages != null) messages.forEach(this::addMessage);
            return this;
        }

        public Builder addUserMessage(String content) {
            return addMessage(Role.USER, content);
        }

        public Builder addAssistantMessage(String content) {
            return addMessage(Role.ASSISTANT, content);
        }

        public ModelRequest build() {
            // 只在构建时冻结历史。路由或指令变化后仍可安全共享同一份消息。
            return new ModelRequest(model, effort, thinkingMode, maxOutputTokens, temperature, systemPrompt,
                    List.copyOf(messages), format, false);
        }
    }
}
