package com.putl.articleservice.mapper.dto;

public record RelatedArticleSignal(Integer articleId, Integer tagId, String code, String name, String dimension) {
}
