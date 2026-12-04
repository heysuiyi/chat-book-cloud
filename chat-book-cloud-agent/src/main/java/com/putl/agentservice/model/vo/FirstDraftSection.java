package com.putl.agentservice.model.vo;

/** 在同一个已确认计划中标识一项有序的首稿节任务。 */
public record FirstDraftSection(String id, int position, int total, String objective, String previousSummary) {
}
