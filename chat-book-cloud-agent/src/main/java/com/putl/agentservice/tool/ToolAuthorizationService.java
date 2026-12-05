package com.putl.agentservice.tool;

import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import org.springframework.stereotype.Service;

@Service
public class ToolAuthorizationService {

    private final WritingPlanService plans;

    public ToolAuthorizationService(WritingPlanService plans) {
        this.plans = plans;
    }

    public void requireDraftProposal(String userId, Integer sessionId, int baseVersion, WritingPlan plan) {
        AgentSessionDO session = plans.requireOwnedSession(sessionId, userId);
        var current = plans.snapshot(session);
        if (session.getTargetDraftId() != null || current.planVersion() != baseVersion || plan == null || plan.goal().isBlank()
                || plan.outline().isEmpty()) {
            throw new IllegalArgumentException("当前会话无法生成首稿，请补充写作目标或重新发起创作");
        }
    }

    public void requireApprovedDraft(String userId, Integer sessionId, int version, WritingPlan approvedPlan) {
        var session = plans.requireOwnedSession(sessionId, userId);
        if (!plans.requireConfirmedPlan(session, version).equals(approvedPlan)) {
            throw new IllegalArgumentException("写作计划已经变化，请重新确认创作");
        }
    }
}
