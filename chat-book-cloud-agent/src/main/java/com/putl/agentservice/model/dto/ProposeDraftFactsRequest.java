package com.putl.agentservice.model.dto;

import java.util.List;

/** 用作者定义的事实目录提取当前章稿的标注候选。 */
public record ProposeDraftFactsRequest(Integer sessionId, Integer draftId, Integer baseVersionNo, List<Fact> catalogue) {

    public record Fact(String factId, String scope, String unit, String description) {
    }
}
