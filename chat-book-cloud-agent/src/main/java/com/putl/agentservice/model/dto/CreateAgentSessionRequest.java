package com.putl.agentservice.model.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "创建 Agent 会话请求")
public class CreateAgentSessionRequest {

    @Schema(description = "会话标题")
    private String title;

    @Schema(description = "可选的工作区 ID")
    private Integer workspaceId;

    @Schema(description = "本次对话选择的文章，可独立于工作区使用")
    private Integer articleId;
}
