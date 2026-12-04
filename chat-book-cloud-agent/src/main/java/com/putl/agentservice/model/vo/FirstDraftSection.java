package com.putl.agentservice.model.vo;

import java.util.List;

/** 在同一个已确认计划中标识一项有序的首稿节任务。 */
public record FirstDraftSection(String id, int position, int total, String objective, String previousSummary) {

    public record Issue(Code code, Integer bodyLine, String message) {
        public enum Code {
            INVALID_TITLE, EMPTY_BODY, HEADING_LEVEL, OPEN_BLOCK,
            OBJECTIVE_GAP, MATERIAL_GAP, UNSUPPORTED_CLAIM
        }
    }

    public record Repair(ArticleDraftResult candidate, List<Issue> issues) {
    }
}
