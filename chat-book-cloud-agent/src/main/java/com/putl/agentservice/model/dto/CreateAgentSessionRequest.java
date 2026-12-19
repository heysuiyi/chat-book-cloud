package com.putl.agentservice.model.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "创建 Agent 会话请求")
public class CreateAgentSessionRequest {

    @Schema(description = "会话标题")
    private String title;

    @Schema(description = "文章工作区 ID，留空时创建独立聊天")
    private Integer articleId;
}
