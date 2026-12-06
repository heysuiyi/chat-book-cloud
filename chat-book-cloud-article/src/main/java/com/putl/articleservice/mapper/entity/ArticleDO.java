package com.putl.articleservice.mapper.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.putl.articleservice.enums.ArticleStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * [Article]实体类  文章表
 *
 * @since 2025-01-13 20:46:01
 */

@Data
@Builder
@TableName("article")
@AllArgsConstructor
@NoArgsConstructor
public class ArticleDO implements Serializable {
    @TableId(value = "id", type = IdType.AUTO)
    //主键id
    private Integer id;

    private Integer workspaceDraftId;

    //作者id
    private Integer userId;

    //作者名
    private String userName;

    //标题
    private String title;

    //封面图
    private String cover;

    // 分类
    private Integer category;

    // 内容类型：0-学习/教程 1-实战/项目
    private Integer contentType;

    //摘要
    private String abstractText;

    // 文章类型：ORIGINAL/REPRINT/TRANSLATION
    private String articleType;

    // 创作声明：逗号分隔 PERSONAL_VIEW/NETWORK_SOURCE/AI_ASSISTED
    private String creationStatement;

    //文章状态 0-待审核 1-审核通过 -1审核失败
    private ArticleStatus status;

    private Integer moderationId;

    public boolean isPubliclyVisible() {
        return status == ArticleStatus.PUBLISHED && moderationId == null;
    }

    //创建时间
    private LocalDateTime createTime;

    private LocalDateTime firstPublishedAt;

    //最后更新时间
    private LocalDateTime updateTime;

}

