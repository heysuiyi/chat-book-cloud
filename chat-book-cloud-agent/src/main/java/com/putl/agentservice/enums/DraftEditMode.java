package com.putl.agentservice.enums;

/**
 * 模型执行策略，由用户选择的写作任务决定。
 * POLISH 适合明确的措辞调整，REWRITE 适合结构改写或需要校验的任务。
 */
public enum DraftEditMode {
    POLISH,
    REWRITE
}
