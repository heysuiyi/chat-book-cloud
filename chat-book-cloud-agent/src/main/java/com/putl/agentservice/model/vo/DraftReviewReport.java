package com.putl.agentservice.model.vo;

import java.util.List;

/** 基于指定正文和资料摘录的审稿结果。位置采用 Markdown 正文的 UTF-16 下标。 */
public record DraftReviewReport(Integer draftId, Integer baseVersionNo, String ruleVersion,
                                List<Finding> findings) {

    public enum SupportStatus {
        SUPPORTED, INSUFFICIENT, MISSING
    }

    /** 正文位置采用左闭右开的区间 [startOffset, endOffset)。 */
    public record Finding(int startOffset, int endOffset, String claim, SupportStatus status,
                          String explanation, List<EvidenceReference> evidence) {
    }

    public record EvidenceReference(String sourceId, String version, String locator, String quote) {
    }
}
