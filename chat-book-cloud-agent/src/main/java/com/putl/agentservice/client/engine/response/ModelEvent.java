package com.putl.agentservice.client.engine.response;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.model.vo.AiInvocationResult.CacheUsage;

/** 渠道内部事件。只有完成事件到达且适配器正常返回后，动作才对调用方可用。 */
public sealed interface ModelEvent {
    record TextDelta(String text) implements ModelEvent {}
    record ReasoningState(boolean active) implements ModelEvent {}
    /** 有摘要编号的内容走公开摘要通道，其他内容沿用渠道原有的思考回调。 */
    record ReasoningDelta(String summaryId, String text) implements ModelEvent {}
    record ToolCall(String name, JsonNode arguments) implements ModelEvent {}
    record Completed(String model, int inputTokens, int outputTokens, CacheUsage cache) implements ModelEvent {}
}
