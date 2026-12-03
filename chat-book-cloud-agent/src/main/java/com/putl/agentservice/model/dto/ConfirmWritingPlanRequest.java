package com.putl.agentservice.model.dto;

/**
 * 确认当前已保存的计划并进入写作。
 *
 * @param sessionId 当前用户的会话 ID
 * @param planVersion 用户确认的版本，必须与服务器当前版本一致
 */
public record ConfirmWritingPlanRequest(Integer sessionId, Integer planVersion) {
}
