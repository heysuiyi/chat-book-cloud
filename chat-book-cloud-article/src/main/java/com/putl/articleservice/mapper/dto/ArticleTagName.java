package com.putl.articleservice.mapper.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Data
public class ArticleTagName {
    private Integer articleId;
    private String tagName;

    public static Map<Integer, List<String>> groupByArticle(List<ArticleTagName> rows) {
        return rows.stream().collect(Collectors.groupingBy(ArticleTagName::getArticleId,
                Collectors.filtering(row -> row.getTagName() != null,
                        Collectors.mapping(ArticleTagName::getTagName, Collectors.toUnmodifiableList()))));
    }
}
