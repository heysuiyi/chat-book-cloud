package com.putl.agentservice.client.engine.response;

/** 一次模型调用的完整结果。原生工具模式下，正文里的示例不能成为第二个动作来源。 */
public record ModelOutput(String text, ModelEvent.ToolCall call, boolean nativeTools) {
}
