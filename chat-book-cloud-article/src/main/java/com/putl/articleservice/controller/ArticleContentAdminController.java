package com.putl.articleservice.controller;

import com.putl.articleservice.controller.dto.AdminArticlePageRequestDTO;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.ArticleReviewContentVO;
import com.putl.articleservice.service.ArticlePageService;
import com.putl.articleservice.service.ArticleModerationService;
import com.putl.articleservice.utils.PageResult;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.mvc.security.annotation.RequireAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 后台文章内容治理接口
 */
@Tag(name = "后台文章内容治理接口")
@RestController
@RequestMapping("/article/admin")
@RequiredArgsConstructor
@Validated
@RequireAdmin
public class ArticleContentAdminController {

    private final ArticlePageService articlePageService;
    private final ArticleModerationService moderation;

    @Operation(summary = "全站文章分页查询（管理员）")
    @GetMapping("/page")
    public CommonResult<PageResult<ArticleListVO>> getAdminFullPage(
            @RequestParam(defaultValue = "1") Integer pageNo,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Boolean moderated,
            @RequestParam(required = false) Boolean reviewPending,
            @RequestParam(required = false) Boolean revisionPending,
            @RequestParam(required = false) Integer category,
            @RequestParam(required = false) Integer contentType,
            @RequestParam(required = false) Integer userId,
            @RequestParam(required = false) @Positive Integer articleId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "desc") String orderDirection) {
        AdminArticlePageRequestDTO request = AdminArticlePageRequestDTO.builder()
                .pageNo(pageNo)
                .pageSize(pageSize)
                .status(status)
                .moderated(moderated)
                .reviewPending(reviewPending)
                .revisionPending(revisionPending)
                .category(category)
                .contentType(contentType)
                .userId(userId)
                .articleId(articleId)
                .keyword(keyword)
                .orderDirection(orderDirection)
                .build();
        return CommonResult.success(articlePageService.getAdminFullPage(request));
    }

    // ==================== 内容治理动作 ====================

    @Operation(summary = "治理下架文章")
    @PutMapping("/{articleId}/unpublish")
    public CommonResult<Void> unpublish(@PathVariable Integer articleId, @Valid @RequestBody Suspension request) {
        moderation.suspend(List.of(articleId), request.reason());
        return CommonResult.success();
    }

    @Operation(summary = "解除治理下架")
    @PutMapping("/{articleId}/restore")
    public CommonResult<Void> restore(@PathVariable Integer articleId, @Valid @RequestBody Restoration request) {
        moderation.restore(articleId, request.moderationId());
        return CommonResult.success();
    }

    @GetMapping("/{articleId}/moderation-reviews/{moderationId}/content")
    public CommonResult<ArticleReviewContentVO> getModerationReviewContent(@PathVariable Integer articleId,
                                                                           @PathVariable Integer moderationId) {
        return CommonResult.success(moderation.getReviewContent(articleId, moderationId));
    }

    @PutMapping("/{articleId}/moderation-reviews/{moderationId}")
    public CommonResult<Void> decideModerationReview(@PathVariable Integer articleId, @PathVariable Integer moderationId,
                                                     @RequestBody ReviewDecision request) {
        moderation.decideReview(articleId, moderationId, request.approved(), request.reason());
        return CommonResult.success();
    }

    @GetMapping("/{articleId}/moderation-revisions/{moderationId}/{revisionId}")
    public CommonResult<ArticleModerationService.RevisionContent> getModerationRevision(@PathVariable Integer articleId,
            @PathVariable Integer moderationId, @PathVariable Integer revisionId) {
        return CommonResult.success(moderation.getRevisionForReview(articleId, moderationId, revisionId));
    }

    @PutMapping("/{articleId}/moderation-revisions/{moderationId}/{revisionId}")
    public CommonResult<Void> decideModerationRevision(@PathVariable Integer articleId, @PathVariable Integer moderationId,
            @PathVariable Integer revisionId, @RequestBody ReviewDecision request) {
        moderation.decideRevision(articleId, moderationId, revisionId, request.approved(), request.reason());
        return CommonResult.success();
    }

    // ==================== 批量操作 ====================

    @Operation(summary = "批量下架")
    @PutMapping("/batch/unpublish")
    public CommonResult<Void> batchUnpublish(@Valid @RequestBody BatchSuspension request) {
        moderation.suspend(request.articleIds(), request.reason());
        return CommonResult.success();
    }

    public record Suspension(@NotBlank @Size(max = 500) String reason) {}
    public record Restoration(@NotNull @Positive Integer moderationId) {}
    public record ReviewDecision(Boolean approved, String reason) {}
    public record BatchSuspension(@NotEmpty @Size(max = 100) List<@NotNull @Positive Integer> articleIds,
                                  @NotBlank @Size(max = 500) String reason) {}
}
