package com.putl.articleservice.service;

import fun.amireux.chat.book.framework.common.utils.JsonUtil;

import java.util.List;
import java.util.Map;

/** Agent 已完成复验后写给 Article 的 JSON 形状，包含实际引用与未引用的输入。 */
public record RepairEvidenceFixture(String operationId, int draftId, int baseVersionNo, String content,
                                    String claim, String version, String excerpt, String quote) {
    public static final String SOURCE = "benchmark";

    public String inputJson() {
        return JsonUtil.toJsonString(Map.of("evidenceFingerprint", "fingerprint", "evidence", List.of(
                Map.of("sourceId", SOURCE, "version", version, "locator", "第 4 页", "excerpt", excerpt),
                Map.of("sourceId", "unused", "version", "v1", "locator", "第 2 页", "excerpt", "未引用资料"))));
    }

    public String resultJson() {
        return JsonUtil.toJsonString(Map.of("operationId", operationId, "draftId", draftId, "baseVersionNo", baseVersionNo,
                "content", content, "status", "VERIFIED", "review", report()));
    }

    public String reportJson() {
        return JsonUtil.toJsonString(report());
    }

    private Map<String, Object> report() {
        int start = content.indexOf(claim);
        var citation = Map.of("sourceId", SOURCE, "version", version, "locator", "第 4 页", "quote", quote);
        var finding = Map.of("claim", claim, "startOffset", start, "endOffset", start + claim.length(),
                "status", "SUPPORTED", "explanation", "与资料一致", "evidence", List.of(citation));
        return Map.of("draftId", draftId, "baseVersionNo", baseVersionNo, "ruleVersion", "evidence-support-v1",
                "evidenceFingerprint", "fingerprint", "findings", List.of(finding));
    }
}
