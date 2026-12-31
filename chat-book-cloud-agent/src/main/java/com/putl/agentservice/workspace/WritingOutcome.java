package com.putl.agentservice.workspace;

/** 业务提交回执。只有可见说明与工作区变化交给页面，后续模型上下文单独保存。 */
public record WritingOutcome(WritingTool tool, String summary, Integer articleId, String modelContext) {}
