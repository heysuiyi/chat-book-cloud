package com.putl.articleservice.api.dto;

/** 完成复验。只有通过复验的运行会携带候选版本的写入请求。 */
public record FinishDraftRepairRequest(Integer draftId, String operationId, String resultJson,
                                       CreateDraftVersionRequest candidate) {
}
