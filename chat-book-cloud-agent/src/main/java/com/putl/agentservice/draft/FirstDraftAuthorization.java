package com.putl.agentservice.draft;

import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.vo.WritingPlan;

/** 首稿生成只消费已批准的素材，不负责创建或执行其他工具。 */
public interface FirstDraftAuthorization {
    record ApprovedDraftMaterial(WritingPlan plan, int sourcePlanVersion) {}

    ApprovedDraftMaterial approvedDraftMaterial(String userId, GenerateDraftRequest request);
    void requireCurrentDraftPlan(String userId, Integer sessionId, int sourcePlanVersion);
    void updateDraftActivity(String userId, GenerateDraftRequest request, String status, String detail);
}
