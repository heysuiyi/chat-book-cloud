package com.putl.agentservice.model.vo;

/** 定点修复预览。复验定位始终相对于此响应中的正文。 */
public record DraftRepairResponse(String operationId, Integer draftId, Integer baseVersionNo, Integer candidateVersionNo,
                                  String content, Change change, Verification status, DraftReviewReport review) {

    public enum Verification {
        VERIFIED, UNRESOLVED, TARGET_NOT_CHECKED
    }

    /** 替换前后的区间使用同一个起点，结束下标均为开区间。 */
    public record Change(int startOffset, int originalEndOffset, int revisedEndOffset, String before, String after) {
    }
}
