package com.putl.articleservice.mapper.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("article_moderation_revision")
public class ArticleModerationRevisionDO {
    @TableId(type = IdType.AUTO)
    private Integer id;
    private Integer moderationId;
    private Integer articleId;
    private Integer authorId;
    private String title;
    private String summary;
    private String content;
    private String contentFormat;
    private String submissionReason;
    private LocalDateTime submittedAt;
    private Boolean approved;
    private String reviewReason;
    private Integer reviewerId;
    private LocalDateTime reviewedAt;
}
