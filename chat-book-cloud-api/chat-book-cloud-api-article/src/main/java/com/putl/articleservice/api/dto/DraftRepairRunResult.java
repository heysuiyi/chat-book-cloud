package com.putl.articleservice.api.dto;

/** resultJson 为空表示运行尚未完成，candidateVersionNo 仅在有已保存候选时存在。 */
public record DraftRepairRunResult(String resultJson, Integer candidateVersionNo) {
}
