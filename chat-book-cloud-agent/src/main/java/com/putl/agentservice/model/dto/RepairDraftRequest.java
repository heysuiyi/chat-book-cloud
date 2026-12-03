package com.putl.agentservice.model.dto;

import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.DraftReviewReport.Finding;

import java.util.List;

/** 用同一份资料复验作者提交的单处修复。 */
public record RepairDraftRequest(Integer sessionId, Integer draftId, Integer baseVersionNo, Finding target,
                                 String replacement, List<Evidence> evidence, String evidenceFingerprint,
                                 String operationId) {

    public RepairDraftRequest(Integer sessionId, Integer draftId, Integer baseVersionNo, Finding target,
                              String replacement, List<Evidence> evidence, String evidenceFingerprint) {
        this(sessionId, draftId, baseVersionNo, target, replacement, evidence, evidenceFingerprint, null);
    }
}
