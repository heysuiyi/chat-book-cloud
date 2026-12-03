package com.putl.articleservice.api.dto;

import lombok.Data;

@Data
public class DraftVersionAdoptRequest {
    private Integer draftId;
    /** 用户确认采用的候选版本号。 */
    private Integer versionNo;

    /** 用户预览所依据的版本，必须与候选记录的基准版本一致。 */
    private Integer baseVersionNo;
}
