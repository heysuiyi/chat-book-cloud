package com.putl.articleservice.mapper.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("article_book_edition")
public class ArticleBookEditionDO {

    @TableId(type = IdType.INPUT)
    private String id;
    private Integer userId;
    private String manifestJson;
    private String markdown;
}
