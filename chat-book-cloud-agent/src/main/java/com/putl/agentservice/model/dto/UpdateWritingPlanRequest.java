package com.putl.agentservice.model.dto;

import com.putl.agentservice.model.vo.WritingPlan;

/**
 * 提交用户编辑的完整计划书。
 *
 * @param sessionId 当前用户的会话 ID
 * @param planVersion 编辑开始时读取的版本，用于拒绝相互覆盖的更新
 * @param plan 编辑后的完整计划内容，省略的列表视为空
 */
public record UpdateWritingPlanRequest(Integer sessionId, Integer planVersion, WritingPlan plan) {
}
