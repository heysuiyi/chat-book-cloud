package com.putl.agentservice.api.http;

import com.putl.agentservice.tool.ToolExecutor;
import com.putl.agentservice.tool.ToolApprovalService.ApprovalState;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ProjectFile;
import java.util.List;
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
    public CommonResult<Object> decide(@RequestBody Decision request) {
        return CommonResult.success(tools.decide(
                UserContext.getUserId(), request.sessionId(), request.approvalId(), request.approved(),
                request.finalConfirmation(), request.files()));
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
