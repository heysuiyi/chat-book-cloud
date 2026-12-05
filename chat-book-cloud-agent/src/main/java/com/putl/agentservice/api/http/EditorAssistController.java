package com.putl.agentservice.api.http;

import com.putl.agentservice.model.dto.EditorAssistRequest;
import com.putl.agentservice.model.vo.EditorAssistResponse;
import com.putl.agentservice.editor.EditorAssistService;
import com.putl.agentservice.editor.EditorConversation;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Agent 编辑器助手")
@RestController
@RequestMapping("/agent/editor")
public class EditorAssistController {

    private final EditorAssistService editorAssistService;
    private final EditorConversation conversations;

    public EditorAssistController(EditorAssistService editorAssistService, EditorConversation conversations) {
        this.editorAssistService = editorAssistService;
        this.conversations = conversations;
    }

    @Operation(summary = "编辑器内续写或改写")
    @PostMapping("/assist")
    public CommonResult<EditorAssistResponse> assist(@RequestBody EditorAssistRequest request) {
        return CommonResult.success(editorAssistService.assist(UserContext.getUserId(), request));
    }

    @GetMapping("/conversation")
    public CommonResult<EditorConversation.History> conversation(@RequestParam(value = "articleId", required = false) Integer articleId,
                                                                 @RequestParam(value = "sessionId", required = false) Integer sessionId) {
        return CommonResult.success(conversations.history(UserContext.getUserId(), articleId, sessionId));
    }
}
