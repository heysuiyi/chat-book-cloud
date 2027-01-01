package com.putl.agentservice.model.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "会话详情响应")
public class AgentSessionDetailResponse {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "等待处理或恢复的审批卡片编号")
    private PendingApproval pendingApproval;

    public record PendingApproval(String approvalId, boolean ready) {}

    @Schema(description = "会话信息")
    private AgentSessionListItemResponse session;

    @Schema(description = "消息列表")
    private List<AgentChatMessageVO> messages;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "恢复请求在当前会话中最后一条已保存的公开消息 ID")
    private Integer recoveredMessageId;

    @Schema(description = "当前草稿")
    private Draft draft;

    private WorkspaceContext workspace;

    /** 记事本模式和当前计划书快照。 */
    private WritingNotebook writingNotebook;

    private BranchSource branchSource;

    public record BranchSource(int sessionId, int messageId) {
    }

    public record Draft(Integer draftId, Integer articleId, String title, String summary, String content,
                        Integer currentVersionNo) {
    }
}
