package com.putl.articleservice.mapper.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("article_draft_repair_run")
public class ArticleDraftRepairRunDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Integer draftId;
    private Integer baseVersionNo;
    private String operationId;
    private String inputJson;
    private String resultJson;
    private Integer candidateVersionNo;
}
