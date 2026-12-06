package com.putl.articleservice.api.dto;

/** 仅续做已持久化的修复结果所关联的采用。 */
public record ResumeDraftRepairRequest(Integer draftId, Integer userId, Integer baseVersionNo, String operationId) {
}
