package com.putl.agentservice.harness;

import com.putl.agentservice.client.task.ToolDescription;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.EditorAssistResponse;
import com.putl.agentservice.workspace.WritingTool;
import online.putl.harness.Harness;
import online.putl.harness.HarnessRuntime;
import online.putl.harness.Role;
import online.putl.harness.client.Decision;
import online.putl.harness.core.RunResult;
import online.putl.harness.runtime.observation.Observation;
import online.putl.harness.runtime.tool.Tool;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** 编辑器仅预览选区替换，不持有工作台写稿、审批或发布能力。 */
public final class SelectionEdit {
    private static final Tool.Spec EDIT = new Tool.Spec(WritingTool.PRECISE_EDIT_DRAFT.id(),
            "仅当用户明确要求改写、润色或删除选区时调用，整段删除时 replacement 可以为空字符串。",
            Map.of("originalText", "逐字复制当前选中文本，含首尾空白和换行", "replacement", "选区修改后的完整 Markdown"));

    private AiInvocationResult<EditorAssistResponse> invocation;
    private String issue;

    public record Result(AiInvocationResult<EditorAssistResponse> invocation, String replacement, String issue) {}

    private SelectionEdit() {}

    public static Result run(String selection,
                             Function<List<ToolDescription>, AiInvocationResult<EditorAssistResponse>> model) {
        return new SelectionEdit().execute(selection, model);
    }

    private Result execute(String selection, Function<List<ToolDescription>, AiInvocationResult<EditorAssistResponse>> model) {
        var run = new HarnessRun();
        var role = new Role("editor", "", Set.of(EDIT.name()));
        // 选区长度由编辑器和渠道决定。第二步包含原文和替换文本，仅在本机消费。
        var harness = Harness.builder().runtime(HarnessRuntime.sequence(role)).maxTurns(2).contextBudget(Integer.MAX_VALUE)
                .tool(new Tool(EDIT, operation -> true, operation -> {
                    var args = operation.call().arguments();
                    try {
                        return new PreciseDraftEdit(args.get("originalText"), args.get("replacement")).replaceSelection(selection);
                    } catch (IllegalArgumentException invalid) {
                        issue = invalid.getMessage();
                        return "";
                    }
                }))
                .model(request -> run.invoke(() -> {
                    // 第二步只接收工具回执。选区和替换文本不会再次送往渠道。
                    if (request.turn() > 1) return new Decision.Finish("");
                    invocation = model.apply(request.tools().stream().map(HarnessRun::describe).toList());
                    var raw = invocation == null ? null : invocation.getData();
                    var call = raw == null ? null : raw.getToolCall();
                    if (call == null) return new Decision.Finish("");
                    if (!EDIT.name().equals(call.name())) {
                        issue = "这次没有收到精确修改工具的返回";
                        return new Decision.Finish("");
                    }
                    var args = new HashMap<String, String>();
                    if (call.originalText() != null) args.put("originalText", call.originalText());
                    if (call.replacement() != null) args.put("replacement", call.replacement());
                    return new Decision.Use(new Tool.Call("selection", EDIT.name(), args));
                })).build();
        var result = run.execute(harness, "编辑器辅助");
        if (result.status() != RunResult.Status.COMPLETED) {
            throw new IllegalStateException("编辑器辅助未正常完成：" + result.status());
        }
        if (issue != null || result.observations().isEmpty()) return new Result(invocation, null, issue);
        var edit = result.observations().get(0);
        return edit.status() == Observation.Status.SUCCESS ? new Result(invocation, edit.text(), null)
                : new Result(invocation, null, "请提供待修改的原文和改写后的内容");
    }
}
