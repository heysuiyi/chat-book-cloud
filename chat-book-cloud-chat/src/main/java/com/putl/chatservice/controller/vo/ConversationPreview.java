package com.putl.chatservice.controller.vo;

import java.time.LocalDateTime;

public record ConversationPreview(Integer userId, String content, LocalDateTime sentTime, Integer messageId,
                                  int unreadCount) {
}
