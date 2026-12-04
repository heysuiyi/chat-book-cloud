package com.putl.articleservice.model.book;

import java.util.List;

/** 同一事实及口径下的跨章数值分歧。每条原文位置采用当前已采用章稿的 UTF-16 区间。 */
public record BookFactConflict(String factId, String scope, String unit, List<Occurrence> occurrences) {

    public record Occurrence(String chapterId, Integer draftId, Integer versionNo, int startOffset, int endOffset,
                             String quote, String value) {
    }
}
