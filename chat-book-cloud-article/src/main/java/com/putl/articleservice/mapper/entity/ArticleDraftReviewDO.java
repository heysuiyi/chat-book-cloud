package com.putl.articleservice.mapper.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("article_draft_review")
public class ArticleDraftReviewDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Integer draftId;
    private Integer versionNo;
    private String reviewId;
    private String inputJson;
    private String reportJson;
}
