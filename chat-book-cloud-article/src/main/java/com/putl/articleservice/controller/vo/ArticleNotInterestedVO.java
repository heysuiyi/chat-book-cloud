package com.putl.articleservice.controller.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;

public record ArticleNotInterestedVO(int articleId, LocalDateTime markedAt, boolean available,
                                     @JsonInclude(JsonInclude.Include.NON_NULL) String title) {
}
