package com.putl.agentservice.tool;

import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.tool.WorkspaceToolActions.Result;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingTool;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Objects;

/** 当前会话的 Markdown 计划读写及其版本校验。 */
@Component
@RequiredArgsConstructor
public class PlanTools {

    private final PlanDocumentService documents;

    ApprovalArguments bind(WritingTool tool, String userId, Integer sessionId, DraftToolCall call) {
        var plan = documents.currentInSession(sessionId, userId);
        tool.requireAvailable(WritingResources.forPlan(plan));
        var document = plan.document();
        if (tool == WritingTool.READ_WRITING_PLAN) {
            return ApprovalArguments.forPlan(document.version(), null);
        }
        // 绑定模型实际读取的版本，避免模型基于旧正文拟出的修改覆盖更新后的计划。
        if (tool == WritingTool.UPDATE_WRITING_PLAN && !Objects.equals(call.basePlanVersion(), document.version())) {
            throw new IllegalArgumentException("请重新读取当前写作计划，再基于最新版本提出修改");
        }
        String markdown = call.markdown();
        if (markdown == null || markdown.isBlank() || markdown.length() > 64000) {
            throw new IllegalArgumentException("请提供有效的 Markdown 计划文档");
        }
        return ApprovalArguments.forPlan(document.version(), markdown);
    }

    Result execute(WritingTool tool, String userId, Integer sessionId, ApprovalArguments args, String approvalId) {
        var plan = documents.currentInSession(sessionId, userId);
        tool.requireAvailable(WritingResources.forPlan(plan));
        var current = plan.document();
        if (current.version() != args.planVersion()) {
            throw new IllegalArgumentException("写作计划已变化，请重新发起操作");
        }
        if (tool != WritingTool.READ_WRITING_PLAN) return saveApprovedPlan(userId, sessionId, args, approvalId);
        return new Result(current, null);
    }

    Result saveApprovedPlan(String userId, Integer sessionId, ApprovalArguments args, String approvalId) {
        return new Result(documents.save(sessionId, userId, args.planVersion(), args.markdown(), approvalId), null);
    }

    boolean hasPlan(Integer sessionId, String userId) {
        return !currentDocument(sessionId, userId).markdown().isBlank();
    }

    PlanDocumentService.Document currentDocument(Integer sessionId, String userId) {
        return documents.current(sessionId, userId);
    }

    WritingPlan planForWriting(Integer sessionId, String userId) {
        return PlanDocumentService.forWriting(currentDocument(sessionId, userId).markdown());
    }

}
