package com.putl.agentservice.model.vo;

import com.putl.articleservice.api.dto.DraftDetailDTO;
import online.putl.harness.runtime.workspace.TextSnapshot;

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
        var excerpt = TextSnapshot.Excerpt.slice(content, 0, null, MAX_EXCERPT_LENGTH);
        Status status = excerpt.end() == content.length() ? Status.FOUND : Status.PARTIAL;
        return new DraftReadObservation(status, draft.getDraftId(), draft.getCurrentVersionNo(), draft.getTitle(),
                draft.getSummary(), excerpt.text(), excerpt.start(), excerpt.end());
    }

    public enum Status {
        FOUND, PARTIAL, UNAVAILABLE
    }
}
