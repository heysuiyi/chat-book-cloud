package com.putl.articleservice.controller.vo;

import java.time.LocalDateTime;

public record ArticleModerationNotice(Integer id, Integer articleId, String articleTitle, String reason,
                                      String actionType, LocalDateTime createTime) {
}
