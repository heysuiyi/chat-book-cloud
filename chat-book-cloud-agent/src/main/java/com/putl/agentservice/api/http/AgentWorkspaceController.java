package com.putl.agentservice.api.http;

import com.putl.agentservice.mapper.AgentWorkspaceMapper.Workspace;
import com.putl.agentservice.session.AgentWorkspaceService;
import com.putl.agentservice.session.AgentWorkspaceService.ArticlePage;
import com.putl.agentservice.session.AgentWorkspaceService.WorkspacePage;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@Tag(name = "创作工作区")
@RestController
@RequiredArgsConstructor
@RequestMapping("/agent/session")
public class AgentWorkspaceController {
    private final AgentWorkspaceService service;

    public record Name(Integer workspaceId, String title) {}
    public record Move(Integer sessionId, Integer workspaceId) {}
    public record ArticleLink(Integer workspaceId, Integer articleId, Boolean linked) {}

    @GetMapping("/workspaces")
    public CommonResult<WorkspacePage> page(@RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "12") int pageSize, @RequestParam(required = false) String keyword) {
        return CommonResult.success(service.page(pageNo, pageSize, keyword));
    }

    @GetMapping("/workspace")
    public CommonResult<Workspace> detail(@RequestParam Integer workspaceId) {
        return CommonResult.success(service.requireOwned(workspaceId));
    }

    @PostMapping("/workspace/create")
    public CommonResult<Workspace> create(@RequestBody Name request) {
        return CommonResult.success(service.create(request.title()));
    }

    @PostMapping("/workspace/rename")
    public CommonResult<Workspace> rename(@RequestBody Name request) {
        return CommonResult.success(service.rename(request.workspaceId(), request.title()));
    }

    @DeleteMapping("/workspace")
    public CommonResult<Boolean> delete(@RequestParam int workspaceId) {
        service.delete(workspaceId);
        return CommonResult.success(true);
    }

    @PostMapping("/move")
    public CommonResult<Boolean> move(@RequestBody Move request) {
        service.move(request.sessionId(), request.workspaceId());
        return CommonResult.success(true);
    }

    @GetMapping("/articles")
    public CommonResult<ArticlePage> articles(@RequestParam(required = false) Integer workspaceId,
            @RequestParam(defaultValue = "false") boolean linkedOnly, @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "12") int pageSize, @RequestParam(required = false) String keyword) {
        return CommonResult.success(service.articles(workspaceId, linkedOnly, pageNo, pageSize, keyword));
    }

    @PostMapping("/workspace/article")
    public CommonResult<Boolean> article(@RequestBody ArticleLink request) {
        if (request.linked() == null) throw new IllegalArgumentException("请选择添加或移除文章");
        service.setArticle(request.workspaceId(), request.articleId(), request.linked());
        return CommonResult.success(true);
    }
}
