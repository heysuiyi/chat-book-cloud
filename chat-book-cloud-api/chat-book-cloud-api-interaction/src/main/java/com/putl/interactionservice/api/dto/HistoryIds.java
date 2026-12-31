package com.putl.interactionservice.api.dto;

import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** 阅读记录先分页，文章不可见时保留原分页位置和记录总数。 */
public record HistoryIds(List<Integer> ids, long total, boolean hasMore) {

    public <T> List<T> inReadOrder(List<T> visible, Function<T, Integer> articleId) {
        var byId = new HashMap<Integer, T>();
        visible.forEach(article -> byId.putIfAbsent(articleId.apply(article), article));
        return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
    }
}
