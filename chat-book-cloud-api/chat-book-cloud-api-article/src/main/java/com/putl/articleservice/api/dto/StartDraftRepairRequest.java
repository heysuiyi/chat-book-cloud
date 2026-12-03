package com.putl.articleservice.api.dto;

/** 开始或恢复指定草稿的修复运行，inputJson 是原始输入快照。 */
public record StartDraftRepairRequest(Integer draftId, Integer baseVersionNo, String operationId, String inputJson) {
}
