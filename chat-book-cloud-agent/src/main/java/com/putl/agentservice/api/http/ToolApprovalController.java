package com.putl.agentservice.api.http;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.notebook.PlanDocumentService.Document;
import com.putl.agentservice.tool.ToolExecutor;
import com.putl.agentservice.tool.ToolApprovalService.ApprovalState;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import java.util.List;
import java.util.Map;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/agent/tools")
public class ToolApprovalController {

    private final ToolExecutor tools;

    public ToolApprovalController(ToolExecutor tools) {
        this.tools = tools;
    }

    @GetMapping("/available")
    public CommonResult<Boolean> available(@RequestParam Integer sessionId, @RequestParam String approvalId) {
        return CommonResult.success(tools.isApprovalAvailable(UserContext.getUserId(), sessionId, approvalId));
    }

    @GetMapping("/status")
    public CommonResult<ApprovalState> status(@RequestParam Integer sessionId, @RequestParam String approvalId) {
        return CommonResult.success(tools.status(UserContext.getUserId(), sessionId, approvalId));
    }

    @PostMapping("/decision")
    public CommonResult<DecisionResponse> decide(@RequestBody Decision request) {
        Object receipt = tools.decide(
                UserContext.getUserId(), request.sessionId(), request.approvalId(), request.approved(),
                request.finalConfirmation(), request.files());
        if (receipt == null) {
            return CommonResult.success(null);
        }
        if (receipt instanceof ToolExecutor.AuthorizedDraftRun run) {
            return CommonResult.success(new DecisionResponse(run.sessionId(), run.approvalId(), null, null, null));
        }
        if (receipt instanceof JsonNode result) {
            JsonNode document = result.path("modelResult");
            Document plan = document.path("markdown").isTextual() && document.path("version").isIntegralNumber()
                    ? new Document(document.get("version").asInt(), document.get("markdown").asText()) : null;
            JsonNode articleId = result.path("editorDraft").path("articleId");
            EditorDraft editorDraft = articleId.isIntegralNumber() ? new EditorDraft(articleId.asInt()) : null;
            return CommonResult.success(new DecisionResponse(null, null, null, plan, editorDraft));
        }
        if (receipt instanceof Map<?, ?> confirmation && Boolean.TRUE.equals(confirmation.get("requiresSecondConfirmation"))) {
            return CommonResult.success(new DecisionResponse(null, null, true, null, null));
        }
        throw new IllegalStateException("未知的工具执行结果");
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DecisionResponse(Integer sessionId, String approvalId, Boolean requiresSecondConfirmation,
                                   Document modelResult, EditorDraft editorDraft) {
    }

    public record EditorDraft(Integer articleId) {
    }

    @PostMapping("/stop")
    public CommonResult<Boolean> stop(@RequestBody Stop request) {
        return CommonResult.success(tools.stopRepair(UserContext.getUserId(), request.sessionId(), request.approvalId()));
    }

    public record Stop(Integer sessionId, String approvalId) {
    }

    public record Decision(Integer sessionId, String approvalId, boolean approved,
                           boolean finalConfirmation, List<ProjectFile> files) {
    }
}
