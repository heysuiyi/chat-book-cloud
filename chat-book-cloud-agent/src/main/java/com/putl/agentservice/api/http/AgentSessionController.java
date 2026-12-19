package com.putl.agentservice.api.http;

import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.dto.BranchAgentSessionRequest;
import com.putl.agentservice.model.dto.CreateAgentSessionRequest;
import com.putl.agentservice.model.vo.AgentChatResponse;
import com.putl.agentservice.model.vo.AgentSessionCreateResponse;
import com.putl.agentservice.model.vo.AgentSessionDetailResponse;
import com.putl.agentservice.model.vo.AgentSessionPageResponse;
import com.putl.agentservice.model.vo.WorkspaceContext;
import com.putl.articleservice.api.dto.WorkspaceArticlePage;
import com.putl.agentservice.api.ChatDelivery;
import com.putl.agentservice.chat.ConversationTurns;
import com.putl.agentservice.session.AgentSessionService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Tag(name = "Agent 会话")
@RestController
@RequestMapping("/agent/session")
public class AgentSessionController {

    private final AgentSessionService agentSessionService;
    private final ChatDelivery chatDelivery;
    private final ConversationTurns conversationTurns;

    public AgentSessionController(AgentSessionService agentSessionService,
                                  ChatDelivery chatDelivery, ConversationTurns conversationTurns) {
        this.agentSessionService = agentSessionService;
        this.chatDelivery = chatDelivery;
        this.conversationTurns = conversationTurns;
    }

    @Operation(summary = "创建会话")
    @PostMapping("/create")
    public CommonResult<AgentSessionCreateResponse> create(@RequestBody CreateAgentSessionRequest request) {
        return CommonResult.success(agentSessionService.createSession(request));
    }

    @Operation(summary = "从助手回答新建分支")
    @PostMapping("/branch")
    public CommonResult<AgentSessionCreateResponse> branch(@RequestBody BranchAgentSessionRequest request) {
        return CommonResult.success(agentSessionService.branchSession(request));
    }

    @Operation(summary = "发送消息并获取回复")
    @PostMapping("/chat")
    public CommonResult<AgentChatResponse> chat(@RequestBody AgentChatRequest request) {
        return CommonResult.success(chatDelivery.chat(request));
    }

    @Operation(summary = "发送消息并流式获取回复")
    @PostMapping(value = {"/chat/stream", "/message/edit/stream"}, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> chatStream(@RequestBody AgentChatRequest request) {
        return ResponseEntity.ok()
                .header("X-Accel-Buffering", "no")
                .header("Cache-Control", "no-cache, no-transform")
                .body(chatDelivery.chatStream(request));
    }

    @Operation(summary = "恢复上一版问答")
    @PostMapping("/message/edit/restore")
    public CommonResult<Boolean> restoreMessage(@RequestBody AgentChatRequest request) {
        conversationTurns.restore(UserContext.getUserId(), request);
        return CommonResult.success(true);
    }

    @Operation(summary = "获取会话详情")
    @GetMapping("/detail")
    public CommonResult<AgentSessionDetailResponse> detail(@RequestParam("sessionId") Integer sessionId) {
        return CommonResult.success(agentSessionService.getSessionDetail(sessionId));
    }

    @Operation(summary = "删除会话")
    @DeleteMapping("/delete")
    public CommonResult<Boolean> delete(@RequestParam("sessionId") Integer sessionId) {
        agentSessionService.deleteSession(sessionId);
        return CommonResult.success(true);
    }

    @Operation(summary = "列出我的文章工作区，包含还没有对话的文章")
    @GetMapping("/workspaces")
    public CommonResult<WorkspaceArticlePage> workspaces(
            @RequestParam(defaultValue = "1") Integer pageNo,
            @RequestParam(defaultValue = "12") Integer pageSize,
            @RequestParam(required = false) String keyword) {
        return CommonResult.success(agentSessionService.getWorkspaces(pageNo, pageSize, keyword));
    }

    @Operation(summary = "查看对话或新工作区当前可用的工具与版本")
    @GetMapping("/context")
    public CommonResult<WorkspaceContext> context(@RequestParam(required = false) Integer sessionId,
                                                  @RequestParam(required = false) Integer articleId) {
        return CommonResult.success(agentSessionService.context(sessionId, articleId));
    }

    public record BindWorkspace(Integer sessionId, Integer articleId) {}

    @Operation(summary = "首次保存文章后将独立聊天归入文章工作区")
    @PostMapping("/bind")
    public CommonResult<WorkspaceContext> bind(@RequestBody BindWorkspace request) {
        return CommonResult.success(agentSessionService.bindWorkspace(request.sessionId(), request.articleId()));
    }

    @Operation(summary = "按文章分页查询对话，省略文章时仅返回独立聊天")
    @GetMapping("/page")
    public CommonResult<AgentSessionPageResponse> page(@RequestParam(value = "pageNo", defaultValue = "1") Integer pageNo,
                                                       @RequestParam(value = "pageSize", defaultValue = "12") Integer pageSize,
                                                       @RequestParam(value = "keyword", required = false) String keyword,
                                                       @RequestParam(value = "articleId", required = false) Integer articleId) {
        return CommonResult.success(agentSessionService.getSessionPage(pageNo, pageSize, keyword, articleId));
    }
}
