package com.putl.agentservice.model.dto;

import com.putl.agentservice.enums.DraftEditMode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "优化草稿请求")
public class OptimizeDraftRequest {

    /** 所属写作记事本。必须是当前用户拥有的会话。 */
    private Integer sessionId;

    @Schema(description = "草稿 ID")
    private Integer draftId;

    @Schema(description = "优化指令")
    private String instruction;

    /** 客户端查看的草稿版本，须与文章服务最新采用的版本相同。 */
    private Integer baseVersionNo;

    /** POLISH 单次润色，REWRITE 多步改写和校验。 */
    private DraftEditMode editMode;
}
