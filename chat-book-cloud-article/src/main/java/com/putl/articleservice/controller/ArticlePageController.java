package com.putl.articleservice.controller;

import com.putl.articleservice.controller.dto.CategoryPageRequestDTO;
import com.putl.articleservice.controller.dto.ContentTypePageRequestDTO;
import com.putl.articleservice.controller.dto.MultiFilterPageRequestDTO;
import com.putl.articleservice.controller.dto.PageRequestDTO;
import com.putl.articleservice.controller.dto.RelatedPageRequestDTO;
import com.putl.articleservice.controller.dto.SearchPageRequestDTO;
import com.putl.articleservice.controller.dto.TagPageRequestDTO;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.TrackedRecommendationPage;
import com.putl.articleservice.service.ArticleListCacheService;
import com.putl.articleservice.service.ArticlePageService;
import com.putl.articleservice.service.ArticleRecommendationTracking;
import com.putl.articleservice.service.ArticleRecommendationTracking.Event;
import com.putl.articleservice.utils.PageResult;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.pojo.ErrorType;
import fun.amireux.chat.book.framework.mvc.security.annotation.RequireAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/article")
@RequiredArgsConstructor
@Tag(name = "文章列表接口")
public class ArticlePageController {

    private final ArticlePageService articlePageService;
    private final ArticleListCacheService articleListCacheService;
    private final ArticleRecommendationTracking recommendationTracking;

    @Operation(summary = "获取热门文章列表")
    @PostMapping("/hotPage")
    public CommonResult<PageResult<ArticleListVO>> getHotPage(@Valid @RequestBody PageRequestDTO request) {
        return CommonResult.success(articleListCacheService.getHotPage(request.getPageNo(), request.getPageSize()));
    }

    @Operation(summary = "获取今日热门文章列表")
    @PostMapping("/todayHotPage")
    public CommonResult<PageResult<ArticleListVO>> getTodayHotPage(@Valid @RequestBody PageRequestDTO request) {
        return CommonResult.success(articleListCacheService.getTodayHotPage(request.getPageNo(), request.getPageSize()));
    }

    @Operation(summary = "根据分类获取文章列表")
    @PostMapping("/categoryPage")
    public CommonResult<PageResult<ArticleListVO>> getCategoryPage(@Valid @RequestBody CategoryPageRequestDTO request) {
        return CommonResult.success(articlePageService.getCategoryPage(request.getPageNo(), request.getPageSize(), request.getCategory()));
    }

    @Operation(summary = "根据关键词搜索文章")
    @PostMapping("/likePage")
    public CommonResult<PageResult<ArticleListVO>> getLikePage(@Valid @RequestBody SearchPageRequestDTO request) {
        return CommonResult.success(articlePageService.getLikePage(request.getPageNo(), request.getPageSize(), request.getKeyword()));
    }

    @Operation(summary = "获取系统推荐文章列表")
    @PostMapping("/systemRecommendPage")
    public CommonResult<TrackedRecommendationPage> getSystemRecommendPage(@Valid @RequestBody PageRequestDTO request) {
        var page = articlePageService.getSystemRecommendPage(request.getPageNo(), request.getPageSize());
        return CommonResult.success(recommendationTracking.recordHomePage(request.getPageNo(), page));
    }

    @Operation(summary = "记录推荐曝光或点击")
    @PostMapping({"/homeRecommendationEvent", "/relatedRecommendationEvent"})
    public CommonResult<Void> recordRecommendationEvent(
            @RequestParam UUID recommendationId, @RequestParam int articleId, @RequestParam Event event) {
        if (articleId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无效的文章 ID");
        }
        recommendationTracking.recordEvent(recommendationId, articleId, event);
        return CommonResult.success();
    }

    @Operation(summary = "获取个性化推荐文章列表")
    @PostMapping("/personalRecommendPage")
    public CommonResult<PageResult<ArticleListVO>> getPersonalRecommendPage(@Valid @RequestBody PageRequestDTO request) {
        return CommonResult.success(articlePageService.getPersonalRecommendPage(request.getPageNo(), request.getPageSize()));
    }

    @Operation(summary = "获取用户历史阅读文章列表")
    @PostMapping("/userHistoryPage")
    public CommonResult<PageResult<ArticleListVO>> getUserHistoryPage(@Valid @RequestBody PageRequestDTO request) {
        Integer userId = Integer.valueOf(UserContext.getUserId());
        return CommonResult.success(articlePageService.getUserHistoryPage(request.getPageNo(), request.getPageSize(), userId));
    }

    @Operation(summary = "获取用户收藏文章列表")
    @PostMapping("/userCollectPage")
    public CommonResult<PageResult<ArticleListVO>> getUserCollectPage(@Valid @RequestBody PageRequestDTO request) {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(ErrorType.ERROR_401);
        }
        return CommonResult.success(articlePageService.getUserCollectPage(request.getPageNo(), request.getPageSize(), Integer.valueOf(userId)));
    }

    @Operation(summary = "获取用户发布的文章列表")
    @PostMapping("/userArticlePage")
    public CommonResult<PageResult<ArticleListVO>> getUserArticlePage(@Valid @RequestBody PageRequestDTO request) {
        Integer userId = Integer.valueOf(UserContext.getUserId());
        return CommonResult.success(articlePageService.getUserArticlePage(request.getPageNo(), request.getPageSize(), userId));
    }

    @Operation(summary = "按发布状态获取当前作者管理的文章")
    @PostMapping("/managedArticlePage")
    public CommonResult<PageResult<ArticleListVO>> getManagedArticlePage(@Valid @RequestBody PageRequestDTO request,
                                                                         @RequestParam(required = false) Integer status) {
        Integer userId = Integer.valueOf(UserContext.getUserId());
        return CommonResult.success(articlePageService.getManagedArticlePage(request.getPageNo(), request.getPageSize(), userId, status));
    }

    @Operation(summary = "获取作者已发布的文章")
    @GetMapping("/authorArticlePage")
    public CommonResult<PageResult<ArticleListVO>> getAuthorArticlePage(@RequestParam Integer userId,
                                                                       @Valid PageRequestDTO request) {
        return CommonResult.success(articlePageService.getUserArticlePage(request.getPageNo(), request.getPageSize(), userId));
    }

    @Operation(summary = "获取用户草稿箱文章列表")
    @PostMapping("/userDraftArticlePage")
    public CommonResult<PageResult<ArticleListVO>> getUserDraftArticlePage(@Valid @RequestBody PageRequestDTO request) {
        Integer userId = Integer.valueOf(UserContext.getUserId());
        return CommonResult.success(articlePageService.getUserDraftArticlePage(request.getPageNo(), request.getPageSize(), userId));
    }

    @Operation(summary = "获取管理员审核文章列表")
    @PostMapping("/adminArticlePage")
    @RequireAdmin
    public CommonResult<PageResult<ArticleListVO>> getAdminArticlePage(@Valid @RequestBody PageRequestDTO request) {
        return CommonResult.success(articlePageService.getAdminArticlePage(request.getPageNo(), request.getPageSize()));
    }

    @Operation(summary = "根据ID列表获取文章")
    @PostMapping("/ids")
    public CommonResult<List<ArticleListVO>> selectIds(@RequestBody List<Integer> ids) {
        return CommonResult.success(articlePageService.selectIds(ids));
    }

    @Operation(summary = "根据内容类型获取文章列表")
    @PostMapping("/contentTypePage")
    public CommonResult<PageResult<ArticleListVO>> getContentTypePage(@Valid @RequestBody ContentTypePageRequestDTO request) {
        return CommonResult.success(articlePageService.getContentTypePage(request.getPageNo(), request.getPageSize(), request.getContentType()));
    }

    @Operation(summary = "根据标签获取文章列表")
    @PostMapping("/tagPage")
    public CommonResult<PageResult<ArticleListVO>> getTagPage(@Valid @RequestBody TagPageRequestDTO request) {
        return CommonResult.success(articleListCacheService.getTagPage(request.getPageNo(), request.getPageSize(), request.getAuthorTagName()));
    }

    @Operation(summary = "多条件筛选文章")
    @PostMapping("/multiFilterPage")
    public CommonResult<PageResult<ArticleListVO>> getMultiFilterPage(@Valid @RequestBody MultiFilterPageRequestDTO request) {
        return CommonResult.success(articlePageService.getMultiFilterPage(request));
    }

    @Operation(summary = "相关推荐文章列表")
    @PostMapping("/relatedPage")
    public CommonResult<TrackedRecommendationPage> getRelatedPage(@Valid @RequestBody RelatedPageRequestDTO request) {
        var page = articlePageService.relatedPage(request.getArticleId(), request.getPageNo(), request.getPageSize());
        return CommonResult.success(recommendationTracking.recordRelatedPage(request.getArticleId(), request.getPageNo(), page));
    }
}
