package com.putl.agentservice.client.engine.dispatch;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ModelDispatchPayloads {
    private ModelDispatchPayloads() {}

    public static Map<String, Object> status(Integer sessionId, ModelDispatchStatus status) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", sessionId);
        payload.put("phase", status.phase().name());
        payload.put("statusText", status.statusText());
        if (status.providerId() != null) payload.put("providerId", status.providerId());
        if (status.modelId() != null) payload.put("modelId", status.modelId());
        return payload;
    }

    public static Map<String, Object> correlate(Map<String, Object> payload, String requestId) {
        if (requestId != null) payload.put("requestId", requestId);
        return payload;
    }

    public static void describeFailure(Map<String, Object> payload, Exception failure) {
        if (failure instanceof ModelDispatchException dispatch) payload.put("code", dispatch.code().name());
    }
}
