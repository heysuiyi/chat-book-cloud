package com.putl.agentservice.model.dto;

/** 会话中的一次聊天或首稿任务，启动和停止使用相同的标识。 */
public interface RunRequest {
    Integer getSessionId();
    String getRequestId();
}
