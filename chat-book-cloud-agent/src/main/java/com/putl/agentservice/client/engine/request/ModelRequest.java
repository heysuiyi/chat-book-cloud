package com.putl.agentservice.client.engine.request;

import lombok.Getter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 单次文本模型调用的只读请求。模型标识由任务配置提供，
 * 系统提示词与按顺序发送的消息由任务构造。厂商适配器负责把这些字段编码为实际 API 请求。
 */
@Getter
public class ModelRequest {

    private final String model;
    private final String effort;
    private final String thinkingMode;

    private final Integer maxOutputTokens;

    private final Double temperature;

    private final String systemPrompt;

    private final List<Message> messages;

    private ModelRequest(Builder builder) {
        this.model = builder.model;
        this.effort = builder.effort;
        this.thinkingMode = builder.thinkingMode;
        this.maxOutputTokens = builder.maxOutputTokens;
        this.temperature = builder.temperature;
        this.systemPrompt = builder.systemPrompt;
        this.messages = Collections.unmodifiableList(new ArrayList<>(builder.messages));
    }

    public ModelRequest withInstructions(String instructions) {
        if (instructions == null || instructions.isBlank()) return this;
        String prompt = systemPrompt == null || systemPrompt.isBlank()
                ? instructions : systemPrompt + "\n\n" + instructions;
        return copy().systemPrompt(prompt).build();
    }

    /**
     * 复制请求并应用已验证的模型及思考档位。提示词和消息保持原顺序。
     */
    public ModelRequest withModel(String model, String effort, String thinkingMode, Integer outputLimit) {
        return copy().model(model).effort(effort, thinkingMode).maxOutputTokens(outputLimit).build();
    }

    private Builder copy() {
        return builder().model(model).effort(effort, thinkingMode).maxOutputTokens(maxOutputTokens)
                .temperature(temperature).systemPrompt(systemPrompt).addMessages(messages);
    }

    public static Builder builder() {
        return new Builder();
    }

    @Getter
    public static class Message {

        private final Role role;

        private final String content;

        private Message(Role role, String content) {
            this.role = role == null ? Role.USER : role;
            this.content = Objects.toString(content, "");
        }

        public static Message of(Role role, String content) {
            return new Message(role, content);
        }
    }

    public enum Role {
        USER,
        ASSISTANT
    }

    public static class Builder {

        private String model;
        private String effort;
        private String thinkingMode;

        private Integer maxOutputTokens;

        private Double temperature;

        private String systemPrompt;

        private final List<Message> messages = new ArrayList<>();

        public Builder model(String model) {
            this.model = model;
            return this;
        }

        public Builder effort(String effort, String thinkingMode) {
            this.effort = effort;
            this.thinkingMode = thinkingMode;
            return this;
        }

        public Builder maxOutputTokens(Integer maxOutputTokens) {
            this.maxOutputTokens = maxOutputTokens;
            return this;
        }

        public Builder temperature(Double temperature) {
            this.temperature = temperature;
            return this;
        }

        public Builder systemPrompt(String systemPrompt) {
            this.systemPrompt = systemPrompt;
            return this;
        }

        public Builder addMessage(Role role, String content) {
            this.messages.add(new Message(role, content));
            return this;
        }

        public Builder addMessage(Message message) {
            if (message != null) {
                this.messages.add(message);
            }
            return this;
        }

        public Builder addMessages(List<Message> messages) {
            if (messages != null) {
                messages.forEach(this::addMessage);
            }
            return this;
        }

        public Builder addUserMessage(String content) {
            return addMessage(Role.USER, content);
        }

        public Builder addAssistantMessage(String content) {
            return addMessage(Role.ASSISTANT, content);
        }

        public ModelRequest build() {
            return new ModelRequest(this);
        }
    }
}
