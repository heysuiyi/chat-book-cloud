package com.putl.agentservice.model.dto;

/**
 * 单次聊天运行的模型覆盖配置。
 *
 * @param providerId 已注册厂商。为空时使用部署默认厂商
 * @param modelId 该厂商的模型 ID。为空时使用任务默认模型
 * @param effort 模型支持的思考档位。为空时保留厂商默认行为
 */
public record AgentModelSelection(String providerId, String modelId, String effort) {
}
