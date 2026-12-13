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
import online.putl.harness.runtime.tool.Tool;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** 编辑器仅预览选区替换，不持有工作台写稿、审批或发布能力。 */
public final class SelectionEdit {
    private static final Tool.Spec EDIT = new Tool.Spec(WritingTool.PRECISE_EDIT_DRAFT.id(),
            "仅当用户明确要求改写、润色或删除选区时调用，整段删除时 replacement 可以为空字符串。", Map.of());
    private static final Role EDITOR = new Role("editor", "", Set.of(EDIT.name()));
    private static final Map<String, String> FIELDS = Map.of(
            "originalText", "逐字复制当前选中文本，含首尾空白和换行", "replacement", "选区修改后的完整 Markdown");

    public record Result(AiInvocationResult<EditorAssistResponse> invocation, String replacement, String issue) {}

    private record Selection(AiInvocationResult<EditorAssistResponse> invocation, PreciseDraftEdit edit) {}

    private SelectionEdit() {}

    public static Result run(String selection,
                             Function<List<ToolDescription>, AiInvocationResult<EditorAssistResponse>> model) {
        var edit = Tool.bound(EDIT, Selection.class, input -> input.edit() != null,
                (invocation, input) -> EDITOR.equals(invocation.role()),
                (invocation, input, progress) -> Tool.Result.complete(apply(input, selection)));
        var harness = Harness.builder().runtime(HarnessRuntime.sequence(EDITOR)).maxTurns(1).stopOnToolFailure()
                .tool(edit)
                .model(request -> decide(model.apply(request.tools().stream()
                        .map(spec -> new ToolDescription(spec.name(), spec.description(), FIELDS)).toList())))
                .build();
        var result = HarnessRun.execute(harness, "编辑器辅助");
        return result.value(Result.class)
                .orElseThrow(() -> new IllegalStateException("编辑器辅助未正常完成：" + result.status()));
    }

    private static Decision decide(AiInvocationResult<EditorAssistResponse> invocation) {
        var raw = invocation == null ? null : invocation.getData();
        var call = raw == null ? null : raw.getToolCall();
        if (call == null) return finish(invocation, null, null);
        if (!EDIT.name().equals(call.name())) return finish(invocation, null, "这次没有收到精确修改工具的返回");
        // 参数名提供给模型，逐字原文和改稿只在本地工具内比对，不写入可见的调用及观察。
        var edit = new PreciseDraftEdit(call.originalText(), call.replacement());
        return new Decision.Use(new Tool.Call("selection", EDIT.name(), Map.of()))
                .withInput(new Selection(invocation, edit));
    }

    private static Decision.Finish apply(Selection input, String selection) {
        try {
            return finish(input.invocation(), input.edit().replaceSelection(selection), null);
        } catch (IllegalArgumentException invalid) {
            return finish(input.invocation(), null, invalid.getMessage());
        }
    }

    private static Decision.Finish finish(AiInvocationResult<EditorAssistResponse> invocation,
                                           String replacement, String issue) {
        return new Decision.Finish("").withValue(new Result(invocation, replacement, issue));
    }
}
