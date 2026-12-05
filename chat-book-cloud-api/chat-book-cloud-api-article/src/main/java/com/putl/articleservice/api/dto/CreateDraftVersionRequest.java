package com.putl.articleservice.api.dto;

import lombok.Data;

@Data
public class CreateDraftVersionRequest {
    private Integer draftId;

    /** 生成候选内容时使用的当前草稿版本。保存期间版本变化时拒绝此次写入。 */
    private Integer baseVersionNo;

    /** 可重试的确认 ID。使用时由 Agent 透传认证后的作者。 */
    private String confirmationId;
    private Integer userId;
    private String title;
    private String summary;
    private String content;
    private String sourceType;
    private String instruction;
}
