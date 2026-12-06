package com.putl.agentservice.model.dto;

public record BranchAgentSessionRequest(Integer sessionId, Integer anchorMessageId, String requestId) {
}
