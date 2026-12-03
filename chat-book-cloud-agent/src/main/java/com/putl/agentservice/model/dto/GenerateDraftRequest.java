package com.putl.agentservice.model.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "生成草稿请求")
public class GenerateDraftRequest {

    @Schema(description = "会话 ID")
    private Integer sessionId;

    /** 用户已确认的计划版本。生成首稿时必填，停止请求按会话定位。 */
    @Schema(description = "已确认的计划书版本")
    private Integer planVersion;
}
