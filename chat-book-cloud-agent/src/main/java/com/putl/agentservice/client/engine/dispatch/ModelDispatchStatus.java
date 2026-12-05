package com.putl.agentservice.client.engine.dispatch;

public record ModelDispatchStatus(Phase phase, String providerId, String modelId) {
    public enum Phase { QUEUED, RUNNING }

    public String statusText() {
        if (phase == Phase.RUNNING) return "正在调用模型…";
        return providerId == null ? "正在等待可用模型…" : "正在等待所选厂商的可用名额…";
    }
}
