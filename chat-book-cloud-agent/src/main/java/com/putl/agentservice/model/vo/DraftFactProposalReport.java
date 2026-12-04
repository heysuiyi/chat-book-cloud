package com.putl.agentservice.model.vo;

import java.util.List;

public record DraftFactProposalReport(Integer draftId, Integer versionNo, String ruleVersion, List<Proposal> proposals,
                                      List<Rejection> rejected, ModelUsage usage) {

    /** 与书稿清单的章节 facts 项对应，位置采用原始 Markdown 的 UTF-16 区间。 */
    public record Proposal(String factId, String scope, String unit, String value, Integer versionNo,
                           int startOffset, int endOffset, String quote) {
    }

    public enum Reason {
        UNKNOWN_FACT, QUOTE_NOT_FOUND, QUOTE_AMBIGUOUS, VALUE_NOT_IN_QUOTE
    }

    public record Rejection(int index, Reason reason) {
    }

    public record ModelUsage(String model, Integer tokenInput, Integer tokenOutput, Integer latencyMs) {
    }
}
