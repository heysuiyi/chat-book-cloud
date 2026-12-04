package com.putl.agentservice.model.dto;

import java.util.List;

/** 审查当前草稿版本。资料摘录由调用方提供，可为空。 */
public record ReviewDraftRequest(Integer sessionId, Integer draftId, Integer baseVersionNo,
                                 List<Evidence> evidence, Boolean archiveForBook) {

    public ReviewDraftRequest(Integer sessionId, Integer draftId, Integer baseVersionNo, List<Evidence> evidence) {
        this(sessionId, draftId, baseVersionNo, evidence, false);
    }

    /** 同一次审稿中 sourceId 唯一。locator 可记录文档链接、页码或段落。 */
    public record Evidence(String sourceId, String version, String locator, String excerpt) {
    }
}
