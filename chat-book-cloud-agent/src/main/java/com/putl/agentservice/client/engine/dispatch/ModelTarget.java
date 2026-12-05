package com.putl.agentservice.client.engine.dispatch;

/** Public model identity retained while a provider slot is pending. */
public record ModelTarget(String providerId, String modelId) {}
