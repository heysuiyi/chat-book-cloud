package com.putl.articleservice.controller;

import com.putl.articleservice.controller.vo.CreatorDashboardVO;
import com.putl.articleservice.service.CreatorDashboardService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/article/creator")
@RequiredArgsConstructor
public class CreatorDashboardController {

    private final CreatorDashboardService dashboardService;

    @Operation(summary = "获取当前作者已发布文章的统计看板")
    @GetMapping("/dashboard")
    public CommonResult<CreatorDashboardVO> getDashboard() {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(401, "请先登录");
        }
        return dashboardService.getDashboard(Integer.parseInt(userId))
                .map(CommonResult::success)
                .orElseGet(() -> CommonResult.error(503, "互动统计暂不可用，请稍后重试"));
    }

    @Operation(summary = "获取作者已发布文章的公开数据和创作日历")
    @GetMapping("/activity")
    public CommonResult<AuthorActivity> getAuthorActivity(@RequestParam int userId) {
        if (userId < 1) return CommonResult.error(400, "作者 ID 无效");
        return dashboardService.getDashboard(userId)
                .map(dashboard -> CommonResult.success(new AuthorActivity(dashboard.totals().articleCount(),
                        dashboard.totals().praiseCount(), dashboard.totals().viewCount(), dashboard.dailyArticles())))
                .orElseGet(() -> CommonResult.error(503, "创作统计暂不可用，请稍后重试"));
    }

    public record AuthorActivity(long articleCount, long praiseCount, long viewCount,
                                 List<CreatorDashboardVO.DailyArticles> dailyArticles) {
    }
}
