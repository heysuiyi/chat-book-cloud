package com.putl.articleservice.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateDraftResponse {
    private Integer draftId;
    private Integer articleId;
    private Integer versionNo;

    /** 同一来源会话和计划版本已经生成时，返回已有草稿并置为 true。 */
    private boolean reused;
}
