package com.putl.agentservice.tool;

import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.tool.ToolRegistry.Resources;
import com.putl.agentservice.tool.WorkspaceToolActions.Arguments;
import com.putl.agentservice.tool.WorkspaceToolActions.Result;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.putl.agentservice.tool.ToolRegistry.Resource.PLAN_DOCUMENT;
import static com.putl.agentservice.tool.ToolRegistry.register;

/** 当前会话的 Markdown 计划读写及其版本校验。 */
@Component
public class PlanTools {

    public static final String READ_WRITING_PLAN = "read_writing_plan";
    public static final String SAVE_WRITING_PLAN = "save_writing_plan";

    private final PlanDocumentService documents;
    private final ToolRegistry registry;

    public PlanTools(PlanDocumentService documents, ToolRegistry registry) {
        this.documents = documents;
        this.registry = registry;
    }

    static List<ToolRegistry.Registration> registrations() {
        return List.of(
                register(PLAN_DOCUMENT, READ_WRITING_PLAN, "查看写作计划", "读取当前会话的 Markdown 计划文档。", Resources::hasPlan),
                register(PLAN_DOCUMENT, SAVE_WRITING_PLAN, "保存写作计划", "写入当前会话的完整 Markdown 计划。markdown 为正文。",
                        resources -> true));
    }

    Arguments bind(String userId, Integer sessionId, DraftToolCall call) {
        var document = documents.current(sessionId, userId);
        registry.requireAvailable(call.name(), Resources.forPlan(document));
        String markdown = call.markdown();
        if (SAVE_WRITING_PLAN.equals(call.name())) {
            if (markdown == null && call.plan() != null) {
                markdown = PlanDocumentService.render(call.plan());
            }
            if (markdown == null || markdown.isBlank() || markdown.length() > 64000) {
                throw new IllegalArgumentException("请提供有效的 Markdown 计划文档");
            }
        }
        return Arguments.forPlan(document.version(), markdown);
    }

    Result execute(String tool, String userId, Integer sessionId, Arguments args) {
        var current = documents.current(sessionId, userId);
        registry.requireAvailable(tool, Resources.forPlan(current));
        if (current.version() != args.planVersion()) {
            throw new IllegalArgumentException("写作计划已变化，请重新发起操作");
        }
        var result = READ_WRITING_PLAN.equals(tool) ? current
                : documents.save(sessionId, userId, args.planVersion(), args.markdown());
        return new Result(result, null);
    }

    boolean hasPlan(Integer sessionId, String userId) {
        return !documents.current(sessionId, userId).markdown().isBlank();
    }

    WritingPlan planForWriting(Integer sessionId, String userId) {
        return PlanDocumentService.forWriting(documents.current(sessionId, userId).markdown());
    }
}
