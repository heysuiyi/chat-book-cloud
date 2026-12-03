package com.putl.articleservice.api.dto;

import lombok.Data;

@Data
public class CreateDraftRequest {
    private Integer userId;
    private Integer sourceSessionId;

    /** Agent 首稿使用的计划版本。提供时与来源会话共同作为重复提交的标识。 */
    private Integer sourcePlanVersion;
    private String title;
    private String summary;
    private String content;
    private String sourceType;
    private String instruction;
}
