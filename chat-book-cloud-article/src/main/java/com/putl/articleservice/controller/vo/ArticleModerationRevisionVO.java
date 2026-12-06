package com.putl.articleservice.controller.vo;

import java.time.LocalDateTime;

public record ArticleModerationRevisionVO(Integer id, String submissionReason, LocalDateTime submittedAt,
                                          Boolean approved, String reason, LocalDateTime reviewedAt) {
}
