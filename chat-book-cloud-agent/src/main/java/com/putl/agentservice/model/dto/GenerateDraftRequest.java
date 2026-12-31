package com.putl.agentservice.model.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "生成草稿请求")
public class GenerateDraftRequest implements RunRequest {

    @Schema(description = "会话 ID")
    private Integer sessionId;

    private String requestId;
    private AgentModelSelection modelSelection;

    /** 旧版生成入口使用的计划版本，工具生成使用 approvalId。 */
    @Schema(description = "旧版入口的计划书版本")
    private Integer planVersion;

    @Schema(description = "首稿生成方式，省略时一次生成")
    private GenerationMode generationMode;

    @Schema(description = "外部首稿生成请求的工具授权 ID")
    private String approvalId;

    public enum GenerationMode {
        SINGLE, SECTIONAL
    }
}
