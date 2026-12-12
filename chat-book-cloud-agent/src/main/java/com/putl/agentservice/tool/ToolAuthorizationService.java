package com.putl.agentservice.tool;

import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.tool.ToolRegistry.DraftState;
import com.putl.agentservice.tool.ToolRegistry.Resources;
import org.springframework.stereotype.Service;

@Service
public class ToolAuthorizationService {

    private final WritingPlanService plans;
    private final ToolRegistry registry;

    public ToolAuthorizationService(WritingPlanService plans, ToolRegistry registry) {
        this.plans = plans;
        this.registry = registry;
    }

    public void requireOwnedSession(String userId, Integer sessionId) {
        plans.requireOwnedSession(sessionId, userId);
    }

    public void requireDraftProposal(String userId, Integer sessionId, WritingPlan plan) {
        AgentSessionDO session = plans.requireOwnedSession(sessionId, userId);
        registry.requireAvailable(DraftTools.START_ARTICLE_DRAFT,
                new Resources(false, session.getTargetDraftId() == null ? DraftState.UNBOUND : DraftState.UNAVAILABLE, false));
        if (plan == null || plan.goal().isBlank() || plan.outline().isEmpty()) {
            throw new IllegalArgumentException("当前会话无法生成首稿，请补充写作目标或重新发起创作");
        }
    }
}
