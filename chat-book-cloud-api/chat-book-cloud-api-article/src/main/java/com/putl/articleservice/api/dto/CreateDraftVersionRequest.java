package com.putl.articleservice.api.dto;

import lombok.Data;

@Data
public class CreateDraftVersionRequest {
    private Integer draftId;

    /** 生成候选内容时使用的当前草稿版本。保存期间版本变化时拒绝此次写入。 */
    private Integer baseVersionNo;
    private String title;
    private String summary;
    private String content;
    private String sourceType;
    private String instruction;
}
