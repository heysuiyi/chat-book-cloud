package com.putl.articleservice.api.dto;

/** 保存当前草稿版本的独立审稿依据。 */
public record SaveDraftReviewRequest(Integer draftId, Integer versionNo, Integer userId, String inputJson, String reportJson,
                                     String approvalId) {
    public SaveDraftReviewRequest(Integer draftId, Integer versionNo, Integer userId, String inputJson, String reportJson) {
        this(draftId, versionNo, userId, inputJson, reportJson, null);
    }
}
