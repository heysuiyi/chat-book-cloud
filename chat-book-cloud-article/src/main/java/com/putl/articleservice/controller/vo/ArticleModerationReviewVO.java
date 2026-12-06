package com.putl.articleservice.controller.vo;

import java.time.LocalDateTime;

public record ArticleModerationReviewVO(String request, LocalDateTime requestedAt,
                                         Boolean approved, String reason, LocalDateTime reviewedAt) {
}
