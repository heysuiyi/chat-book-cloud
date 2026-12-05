package com.putl.agentservice.model.dto;

/**
 * 单次聊天运行的模型覆盖配置。
 *
 * @param providerId 已注册厂商。为空时使用部署默认厂商
 * @param modelId 该厂商的模型 ID。为空时使用任务默认模型
 * @param effort 模型支持的思考档位。为空时保留厂商默认行为
 */
public record AgentModelSelection(String providerId, String modelId, String effort, Mode mode) {
    public AgentModelSelection(String providerId, String modelId, String effort) {
        this(providerId, modelId, effort, null);
    }

    public AgentModelSelection {
        if (mode == Mode.AUTO && (hasText(providerId) || hasText(modelId) || hasText(effort))) {
            throw new IllegalArgumentException("自动选择不能同时指定厂商、模型或思考档位");
        }
        if (mode == Mode.FIXED && (!hasText(providerId) || !hasText(modelId))) {
            throw new IllegalArgumentException("指定模式需要提供厂商和模型");
        }
    }

    public boolean automatic() {
        return mode == Mode.AUTO;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public enum Mode { AUTO, FIXED }
}
