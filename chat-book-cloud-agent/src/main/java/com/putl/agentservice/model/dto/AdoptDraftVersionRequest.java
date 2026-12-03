package com.putl.agentservice.model.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "采用草稿版本请求")
public class AdoptDraftVersionRequest {

    /** 所属写作记事本。 */
    private Integer sessionId;

    @Schema(description = "草稿 ID")
    private Integer draftId;

    @Schema(description = "版本号")
    private Integer versionNo;

    /** 候选预览显示的基准版本。过期时保留当前草稿。 */
    private Integer baseVersionNo;
}
