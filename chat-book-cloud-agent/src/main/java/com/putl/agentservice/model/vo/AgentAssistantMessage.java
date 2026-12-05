package com.putl.agentservice.model.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Agent 结构化回复")
public class AgentAssistantMessage {

    @Schema(description = "消息类型，text / interactive_form / project_candidate / tool_approval")
    private String messageType;

    @Schema(description = "文本内容")
    private String content;

    @Schema(description = "交互式表单载荷")
    private InteractiveFormPayload payload;

    /** 对话模型提出的未确认写作计划，服务端绑定基准版本。 */
    private WritingPlan planProposal;

    /** 模型明确请求记录本轮形成的创作决定，缺省为 false。 */
    private boolean updateNotebook;

    private DraftToolCall toolCall;

    public record DraftToolCall(String name, WritingPlan plan, String instruction, String editMode, Integer candidateVersionNo,
                                List<Fact> facts, String reviewResultId, Integer findingIndex, String replacement,
                                List<Evidence> evidence, Boolean archiveForBook, String markdown) {
        public DraftToolCall(String name, WritingPlan plan) {
            this(name, plan, null);
        }

        public DraftToolCall(String name, WritingPlan plan, String instruction) {
            this(name, plan, instruction, null, null, null, null, null, null, null, null, null);
        }
    }
}
