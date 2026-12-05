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

    @Schema(description = "首稿生成方式，省略时一次生成")
    private GenerationMode generationMode;

    @Schema(description = "外部首稿生成请求的工具授权 ID")
    private String approvalId;

    public enum GenerationMode {
        SINGLE, SECTIONAL
    }
}
