package com.putl.agentservice.model.vo;

import com.putl.agentservice.enums.DraftEditMode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "草稿优化响应")
public class DraftOptimizeResponse {

    @Schema(description = "草稿 ID")
    private Integer draftId;

    @Schema(description = "候选版本号")
    private Integer candidateVersionNo;

    /** 候选生成时使用的草稿版本，采用时需要原样提交。 */
    private Integer baseVersionNo;

    /** 创建本候选时所用的写作任务。 */
    private DraftEditMode editMode;

    @Schema(description = "候选标题")
    private String title;

    @Schema(description = "候选摘要")
    private String summary;

    @Schema(description = "候选内容")
    private String content;
}
