package com.putl.userservice.controller.vo;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

public record FollowNotification(Long id, Integer senderId, String senderName, String actionType,
                                 @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createTime,
                                 boolean following) {
}
