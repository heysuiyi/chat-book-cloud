package com.putl.agentservice.model.vo;

import com.putl.articleservice.api.dto.DraftDetailDTO;

import java.util.Objects;

/** 工具只暴露当前已采用版的有界正文和来源。 */
public record DraftReadObservation(Status status, Integer draftId, Integer versionNo,
                                   String title, String summary, String excerpt, int startOffset, int endOffset) {

    private static final int MAX_EXCERPT_LENGTH = 12_000;

    public static DraftReadObservation from(DraftDetailDTO draft) {
        if (draft == null) {
            return new DraftReadObservation(Status.UNAVAILABLE, null, null, null, null, null, 0, 0);
        }
        String content = Objects.toString(draft.getContent(), "");
        int end = Math.min(content.length(), MAX_EXCERPT_LENGTH);
        // 区间以 UTF-16 计数，同时保持字符完整。
        if (end < content.length() && Character.isSurrogatePair(content.charAt(end - 1), content.charAt(end))) {
            end--;
        }
        Status status = end == content.length() ? Status.FOUND : Status.PARTIAL;
        return new DraftReadObservation(status, draft.getDraftId(), draft.getCurrentVersionNo(), draft.getTitle(),
                draft.getSummary(), content.substring(0, end), 0, end);
    }

    public enum Status {
        FOUND, PARTIAL, UNAVAILABLE
    }
}
