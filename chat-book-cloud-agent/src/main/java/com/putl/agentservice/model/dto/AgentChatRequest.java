package com.putl.agentservice.model.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "Agent 聊天请求")
public class AgentChatRequest implements RunRequest {

    @Schema(description = "会话 ID")
    private Integer sessionId;

    private String requestId;

    private Integer replaceMessageId;

    @Schema(description = "回复中断且尚未收到消息 ID 时，用原发送请求编号定位最后一条提问")
    private String replaceRequestId;

    private Integer expectedReplyId;

    public boolean replacesMessage() {
        return replaceMessageId != null || replaceRequestId != null;
    }

    @Schema(description = "消息内容")
    private String content;

    @Schema(description = "本次发送时的账号权限，manual 或 full-access。旧客户端省略时由本人确认")
    private String approvalMode;

    @Schema(description = "仅本条消息可用的项目资料引用")
    private String projectInputId;

    @Schema(description = "作者在菜单中明确选择的无参操作，与对话工具沿用同一权限")
    private String requestedTool;

    @Schema(description = "交互式表单回答")
    private InteractionResponseRequest interactionResponse;

    private String toolResultApprovalId;

    /** HTTP、SSE 与 WebSocket 共用的单轮模型配置。为空时使用部署默认值。 */
    private AgentModelSelection modelSelection;
}
