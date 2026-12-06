package com.putl.agentservice.tool;

import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.tool.ToolRegistry.Resources;
import com.putl.agentservice.tool.WorkspaceToolActions.Arguments;
import com.putl.agentservice.tool.WorkspaceToolActions.Result;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

import static com.putl.agentservice.tool.ToolRegistry.Resource.PLAN_DOCUMENT;
import static com.putl.agentservice.tool.ToolRegistry.register;

/** 当前会话的 Markdown 计划读写及其版本校验。 */
@Component
public class PlanTools {

    public static final String READ_WRITING_PLAN = "read_writing_plan";
    public static final String SAVE_WRITING_PLAN = "save_writing_plan";
    public static final String UPDATE_WRITING_PLAN = "update_writing_plan";

    private final PlanDocumentService documents;
    private final ToolRegistry registry;

    public PlanTools(PlanDocumentService documents, ToolRegistry registry) {
        this.documents = documents;
        this.registry = registry;
    }

    static List<ToolRegistry.Registration> registrations() {
        return List.of(
                register(PLAN_DOCUMENT, READ_WRITING_PLAN, "查看写作计划", "读取当前会话的 Markdown 计划文档。", Resources::hasPlan),
                register(PLAN_DOCUMENT, SAVE_WRITING_PLAN, "创建写作计划", "为当前会话创建计划。markdown 为完整正文。",
                        resources -> resources.canWritePlan() && !resources.hasPlan()),
                register(PLAN_DOCUMENT, UPDATE_WRITING_PLAN, "修改写作计划",
                        "读取现有计划后提交修改。basePlanVersion 为读取到的版本，markdown 为修改后的完整正文。",
                        resources -> resources.canWritePlan() && resources.hasPlan()));
    }

    Arguments bind(String userId, Integer sessionId, DraftToolCall call) {
        var plan = documents.currentInSession(sessionId, userId);
        registry.requireAvailable(call.name(), Resources.forPlan(plan));
        var document = plan.document();
        if (READ_WRITING_PLAN.equals(call.name())) {
            return Arguments.forPlan(document.version(), null);
        }
        // 绑定模型实际读取的版本，避免模型基于旧正文拟出的修改覆盖更新后的计划。
        if (UPDATE_WRITING_PLAN.equals(call.name()) && !Objects.equals(call.basePlanVersion(), document.version())) {
            throw new IllegalArgumentException("请重新读取当前写作计划，再基于最新版本提出修改");
        }
        String markdown = call.markdown();
        if (markdown == null || markdown.isBlank() || markdown.length() > 64000) {
            throw new IllegalArgumentException("请提供有效的 Markdown 计划文档");
        }
        return Arguments.forPlan(document.version(), markdown);
    }

    Result execute(String tool, String userId, Integer sessionId, Arguments args, String approvalId) {
        var plan = documents.currentInSession(sessionId, userId);
        registry.requireAvailable(tool, Resources.forPlan(plan));
        var current = plan.document();
        if (current.version() != args.planVersion()) {
            throw new IllegalArgumentException("写作计划已变化，请重新发起操作");
        }
        var result = READ_WRITING_PLAN.equals(tool) ? current
                : documents.save(sessionId, userId, args.planVersion(), args.markdown(), approvalId);
        return new Result(result, null);
    }

    Result recoverApprovedSave(String userId, Integer sessionId, Arguments args, String approvalId) {
        return new Result(documents.recoverApprovedSave(sessionId, userId, args.planVersion(), args.markdown(), approvalId), null);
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

    static boolean writesPlan(String tool) {
        return SAVE_WRITING_PLAN.equals(tool) || UPDATE_WRITING_PLAN.equals(tool);
    }
}
