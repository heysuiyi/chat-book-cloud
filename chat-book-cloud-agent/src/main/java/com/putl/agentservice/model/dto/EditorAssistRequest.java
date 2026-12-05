package com.putl.agentservice.model.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "编辑器 AI 辅助请求")
public class EditorAssistRequest {

    @Schema(description = "编辑器当前文章 ID")
    private Integer articleId;

    @Schema(description = "从创作会话进入编辑器时的会话 ID")
    private Integer sessionId;

    @Schema(description = "任务模式，CONTINUE / EDIT")
    private String mode;

    @Schema(description = "应用目标，REPLACE_DRAFT / REPLACE_SELECTION / CHAT_ONLY / INSERT_AT_CURSOR / APPEND_TO_END")
    private String applyTarget;

    @Schema(description = "用户指令")
    private String instruction;

    @Schema(description = "当前标题")
    private String title;

    @Schema(description = "当前摘要")
    private String summary;

    @Schema(description = "当前正文。REPLACE_DRAFT 接收完整 HTML，其余目标接收纯文本")
    private String content;

    @Schema(description = "当前选中文本")
    private String selectedText;

}
