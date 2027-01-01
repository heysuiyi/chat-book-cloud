package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.ModelTool;
import java.util.Map;

/** 本轮模型工具的公开信息。调用凭据、目标和回执留在服务端。 */
public record ToolDescription(String name, String description, Map<String, String> parameters) {
    public ToolDescription {
        parameters = Map.copyOf(parameters);
    }

    ModelTool definition(boolean hasPlan) {
        return new ModelTool(name, description, TaskSchemas.tool(name, hasPlan));
    }
}
