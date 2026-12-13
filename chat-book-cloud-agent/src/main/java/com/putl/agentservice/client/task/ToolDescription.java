package com.putl.agentservice.client.task;

import java.util.Map;

/** 仅供构造本轮提示词。调用凭据、目标和回执留在服务端。 */
public record ToolDescription(String name, String description, Map<String, String> parameters) {
    public ToolDescription {
        parameters = Map.copyOf(parameters);
    }
}
