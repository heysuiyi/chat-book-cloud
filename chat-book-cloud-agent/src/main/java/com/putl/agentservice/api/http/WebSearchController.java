package com.putl.agentservice.api.http;

import com.putl.agentservice.tool.ToolExecutor;
import com.putl.agentservice.tool.WebSearch;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/agent/tools")
public record WebSearchController(ToolExecutor tools) {
    public record Query(Integer sessionId, String query) {}

    @PostMapping("/web-search")
    public CommonResult<List<WebSearch.Hit>> search(@RequestBody Query request) {
        return CommonResult.success(tools.searchWeb(UserContext.getUserId(), request.sessionId(), request.query()));
    }
}
