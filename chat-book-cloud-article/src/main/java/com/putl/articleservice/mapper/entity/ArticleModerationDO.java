package com.putl.articleservice.mapper.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("article_moderation")
public class ArticleModerationDO {
    @TableId(type = IdType.AUTO)
    private Integer id;
    private Integer articleId;
    private Integer authorId;
    private String articleTitle;
    private LocalDateTime articleUpdatedAt;
    private String reason;
    private Integer operatorId;
    private LocalDateTime createTime;
    private Integer restoredBy;
    private LocalDateTime restoredAt;
    private String reviewRequest;
    private LocalDateTime reviewRequestedAt;
    private Boolean reviewApproved;
    private String reviewReason;
    private Integer reviewerId;
    private LocalDateTime reviewedAt;
}
