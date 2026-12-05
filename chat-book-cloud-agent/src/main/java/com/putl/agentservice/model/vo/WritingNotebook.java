package com.putl.agentservice.model.vo;

import com.putl.agentservice.enums.NotebookMode;

/**
 * 供客户端读取的计划书快照。
 *
 * @param mode 聊天或写作状态
 * @param planVersion 当前计划版本，0 表示还没有保存过计划
 * @param plan 当前计划内容。进入写作后，该版本冻结并作为首稿输入。旧草稿会话可能没有计划
 */
public record WritingNotebook(NotebookMode mode, int planVersion, WritingPlan plan) {
    public boolean hasDraftableOutline() {
        return planVersion > 0 && plan != null && !plan.goal().isBlank() && !plan.outline().isEmpty();
    }
}
