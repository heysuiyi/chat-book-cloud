package com.putl.articleservice.controller;

import com.putl.articleservice.controller.dto.PageRequestDTO;
import com.putl.articleservice.controller.vo.ArticleCommandResult;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.ArticleModerationNotice;
import com.putl.articleservice.controller.vo.ArticleVO;
import com.putl.articleservice.service.ArticleListCacheService;
import com.putl.articleservice.service.ArticleModerationService;
import com.putl.articleservice.service.ArticleService;
import com.putl.articleservice.utils.PageResult;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "文章服务")
@RestController
@RequestMapping("/article")
@RequiredArgsConstructor
public class ArticleController {

    private final ArticleService articleService;
    private final ArticleListCacheService articleListCacheService;
    private final ArticleModerationService moderation;

    @GetMapping("/moderation-notices")
    public CommonResult<List<ArticleModerationNotice>> getModerationNotices() {
        return CommonResult.success(moderation.getAuthorNotices());
    }

    @PostMapping("/moderation-reviews")
    public CommonResult<Void> requestModerationReview(@RequestBody ModerationReviewRequest request) {
        moderation.requestReview(request.articleId(), request.moderationId(), request.reason());
        return CommonResult.success();
    }

    public record ModerationReviewRequest(Integer articleId, Integer moderationId, String reason) {}

    @GetMapping("/{articleId}/moderation-revisions/{moderationId}")
    public CommonResult<ArticleModerationService.RevisionContent> getModerationRevisionBase(@PathVariable Integer articleId,
                                                                                            @PathVariable Integer moderationId) {
        return CommonResult.success(moderation.getRevisionBase(articleId, moderationId));
    }

    @PostMapping("/{articleId}/moderation-revisions/{moderationId}")
    public CommonResult<Void> submitModerationRevision(@PathVariable Integer articleId, @PathVariable Integer moderationId,
                                                       @RequestBody ModerationRevisionRequest request) {
        moderation.submitRevision(articleId, moderationId, new ArticleModerationService.RevisionContent(
                request.title(), request.summary(), request.content(), request.contentFormat()), request.reason());
        return CommonResult.success();
    }

    public record ModerationRevisionRequest(String title, String summary, String content, String contentFormat, String reason) {}

    @Operation(summary = "保存草稿")
    @PostMapping("/saveDraft")
    public CommonResult<ArticleCommandResult> saveDraft(@RequestBody ArticleVO articleVO) {
        return CommonResult.success(articleService.saveDraft(articleVO));
    }

    @Operation(summary = "重命名文章工作区")
    @PostMapping("/rename")
    public CommonResult<ArticleCommandResult> rename(@RequestBody RenameArticleRequest request) {
        return CommonResult.success(articleService.renameArticle(request.articleId(), request.title(),
                request.originalTitle(), request.currentVersionNo()));
    }

    public record RenameArticleRequest(Integer articleId, String title, String originalTitle, Integer currentVersionNo) {}

    @Operation(summary = "发布文章")
    @PostMapping("/publish")
    public CommonResult<ArticleCommandResult> publish(@RequestBody ArticleVO articleVO) {
        return CommonResult.success(articleService.publish(articleVO));
    }

    @Operation(summary = "兼容旧版添加文章接口")
    @PostMapping("/add")
    public CommonResult<ArticleCommandResult> addArticle(@RequestBody ArticleVO articleVO) {
        return CommonResult.success(articleService.saveDraft(articleVO));
    }

    @Operation(summary = "兼容旧版更新文章接口")
    @PostMapping("/update")
    public CommonResult<ArticleCommandResult> updateArticle(@RequestBody ArticleVO articleVO) {
        return CommonResult.success(articleService.saveDraft(articleVO));
    }

    @Operation(summary = "分页查询文章")
    @PostMapping("/queryPage")
    public CommonResult<PageResult<ArticleVO>> queryPage(
        @RequestParam Integer pageNum,
        @RequestParam Integer pageSize) {
        return CommonResult.success(articleService.queryPage(pageNum, pageSize));
    }

    @Operation(summary = "获取最新文章列表")
    @PostMapping("/latest")
    public CommonResult<PageResult<ArticleListVO>> getLatestArticles(@Valid @RequestBody PageRequestDTO request) {
        return CommonResult.success(articleListCacheService.getNewPage(request.getPageNo(), request.getPageSize()));
    }

    @Operation(summary = "查询文章详情")
    @GetMapping("/query")
    public CommonResult<ArticleVO> getArticleInfo(@Parameter(description = "文章ID") @RequestParam("id") Integer id) {
        return CommonResult.success(articleService.getArticleInfo(id));
    }

    @Operation(summary = "删除文章")
    @DeleteMapping("/delete")
    public CommonResult<Void> deleteArticle(@Parameter(description = "文章ID") @RequestParam("id") Integer id) {
        articleService.deleteArticle(id);
        return CommonResult.success();
    }

    @DeleteMapping("/draft")
    public CommonResult<Void> deleteDraft(@RequestParam("id") Integer id) {
        articleService.transitionOwnedArticle(id, true);
        return CommonResult.success();
    }

    @PostMapping("/unpublish")
    public CommonResult<Void> unpublish(@RequestParam("id") Integer id) {
        articleService.transitionOwnedArticle(id, false);
        return CommonResult.success();
    }

    @PostMapping("/republish")
    public CommonResult<Void> republish(@RequestParam("id") Integer id) {
        articleService.republishOwnedArticle(id);
        return CommonResult.success();
    }

    @Operation(summary = "查询文章总数")
    @GetMapping("/queryCount")
    public CommonResult<Long> queryCount() {
        return CommonResult.success(articleService.count());
    }

    @Operation(summary = "查询待审核文章总数")
    @GetMapping("/queryPendingReviewCount")
    public CommonResult<Long> queryPendingReviewCount() {
        return CommonResult.success(articleService.countPendingReview());
    }
}
