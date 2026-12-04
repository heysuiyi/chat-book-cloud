package com.putl.agentservice.model.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** 基于指定正文和资料摘录的审稿结果。位置采用 Markdown 正文的 UTF-16 下标。 */
public record DraftReviewReport(Integer draftId, Integer baseVersionNo, String ruleVersion, String evidenceFingerprint,
                                List<Finding> findings, String archiveId) {

    public DraftReviewReport(Integer draftId, Integer baseVersionNo, String ruleVersion, String evidenceFingerprint,
                             List<Finding> findings) {
        this(draftId, baseVersionNo, ruleVersion, evidenceFingerprint, findings, null);
    }

    public enum SupportStatus {
        SUPPORTED, INSUFFICIENT, MISSING
    }

    /** 正文位置采用左闭右开的区间 [startOffset, endOffset)。 */
    public record Finding(int startOffset, int endOffset, String claim, SupportStatus status,
                          String explanation, List<EvidenceReference> evidence) {
    }

    /** 坐标相对于本次审稿的资料摘录，采用 UTF-16 半开区间。重复引用与旧报告没有坐标。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EvidenceReference(String sourceId, String version, String locator, String quote,
                                    Integer excerptStartOffset, Integer excerptEndOffset) {
        public EvidenceReference(String sourceId, String version, String locator, String quote) {
            this(sourceId, version, locator, quote, null, null);
        }
    }

    /** 复验任务需要检查的定点修复及其原问题。 */
    public record ReviewFocus(int startOffset, String originalClaim, String explanation, String revisedClaim) {
    }
}
