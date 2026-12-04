package com.putl.articleservice.model.book;

import java.util.List;

/** 已采用章稿版本能回查的审稿依据。区间为该版 Markdown 的 UTF-16 左闭右开区间。 */
public record BookChapterEvidence(String chapterId, Integer draftId, Integer versionNo, String operationId,
                                  String ruleVersion, String evidenceFingerprint, List<Claim> claims, Origin origin,
                                  Integer reviewedVersionNo) {
    public BookChapterEvidence {
        origin = origin == null ? Origin.REPAIR : origin;
        reviewedVersionNo = reviewedVersionNo == null ? versionNo : reviewedVersionNo;
    }

    public enum Origin {
        REPAIR, REVIEW
    }
    public record Claim(int startOffset, int endOffset, String claim, String explanation, List<Quote> evidence) {
    }

    public record Quote(String sourceId, String version, String locator, String quote) {
    }
}
