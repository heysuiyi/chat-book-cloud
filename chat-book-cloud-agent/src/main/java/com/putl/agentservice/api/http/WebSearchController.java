package com.putl.agentservice.api.http;

import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.tool.WebSearch;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/agent/tools")
public record WebSearchController(WritingPlanService plans, WebSearch web) {
    public record Query(Integer sessionId, String query) {}

    @PostMapping("/web-search")
    public CommonResult<List<WebSearch.Hit>> search(@RequestBody Query request) {
        plans.requireOwnedSession(request.sessionId(), UserContext.getUserId());
        return CommonResult.success(web.search(request.query()));
    }
}
