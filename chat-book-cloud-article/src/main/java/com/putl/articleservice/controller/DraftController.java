package com.putl.articleservice.controller;

import com.putl.articleservice.api.dto.ArchivedDraftReview;
import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.DraftRepairRunResult;
import com.putl.articleservice.api.dto.DraftVersionAdoptRequest;
import com.putl.articleservice.api.dto.FinishDraftRepairRequest;
import com.putl.articleservice.api.dto.StartDraftRepairRequest;
import com.putl.articleservice.api.dto.ResumeDraftRepairRequest;
import com.putl.articleservice.api.dto.SaveDraftReviewRequest;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.api.dto.WorkspaceArticlePage;
import com.putl.articleservice.service.DraftService;
import com.putl.articleservice.service.ArticleService;
import com.putl.articleservice.service.DraftReviewArchive;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "草稿服务")
@RestController
@RequestMapping("/draft")
@RequiredArgsConstructor
public class DraftController {

    private final DraftService draftService;
    private final DraftReviewArchive reviewArchive;
    private final ArticleService articles;

    @PostMapping("/internal/article/status")
    public CommonResult<String> changeArticle(@RequestBody WorkspaceArticleCommand command) {
        return CommonResult.success(articles.changeWorkspaceArticle(command));
    }

    @GetMapping("/internal/article/publication-receipt")
    public CommonResult<String> findPublicationReceipt(@RequestParam("articleId") Integer articleId,
            @RequestParam("draftId") Integer draftId, @RequestParam("userId") Integer userId,
            @RequestParam("version") Integer version, @RequestParam("approvalId") String approvalId,
            @RequestParam(value = "action", defaultValue = "PUBLISH") WorkspaceArticleCommand.Action action) {
        return CommonResult.success(articles.findPublicationReceipt(articleId, draftId, userId, version, approvalId, action));
    }

    @GetMapping("/internal/article/detail")
    public CommonResult<DraftDetailDTO> getWorkspaceArticle(@RequestParam("userId") Integer userId,
                                                           @RequestParam("articleId") Integer articleId) {
        return CommonResult.success(articles.getWorkspaceArticle(userId, articleId));
    }

    @PostMapping("/internal/article/page")
    public CommonResult<WorkspaceArticlePage> pageWorkspaceArticles(@RequestParam("userId") Integer userId,
            @RequestParam("pageNo") Integer pageNo, @RequestParam("pageSize") Integer pageSize,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestBody(required = false) List<Integer> matchingArticleIds) {
        return CommonResult.success(articles.pageWorkspaceArticles(userId, pageNo, pageSize, keyword, matchingArticleIds));
    }

    @Operation(summary = "创建草稿")
    @PostMapping("/internal/create")
    public CommonResult<CreateDraftResponse> create(@RequestBody CreateDraftRequest request) {
        return CommonResult.success(draftService.createDraft(request));
    }

    @Operation(summary = "创建草稿版本")
    @PostMapping("/internal/version/create")
    public CommonResult<CreateDraftResponse> createVersion(@RequestBody CreateDraftVersionRequest request) {
        return CommonResult.success(draftService.createDraftVersion(request));
    }

    @PostMapping("/internal/repair/start")
    public CommonResult<DraftRepairRunResult> startRepair(@RequestBody StartDraftRepairRequest request) {
        return CommonResult.success(draftService.startDraftRepair(request));
    }

    @PostMapping("/internal/repair/finish")
    public CommonResult<DraftRepairRunResult> finishRepair(@RequestBody FinishDraftRepairRequest request) {
        return CommonResult.success(draftService.finishDraftRepair(request));
    }

    @GetMapping("/internal/repair/completed")
    public CommonResult<DraftRepairRunResult> findCompletedDraftRepair(@RequestParam("draftId") Integer draftId,
            @RequestParam("userId") Integer userId, @RequestParam("baseVersionNo") Integer baseVersionNo,
            @RequestParam("operationId") String operationId) {
        return CommonResult.success(draftService.findCompletedDraftRepair(draftId, userId, baseVersionNo, operationId));
    }

    @PostMapping("/internal/repair/resume-adoption")
    public CommonResult<DraftRepairRunResult> resumeDraftRepairAdoption(@RequestBody ResumeDraftRepairRequest request) {
        return CommonResult.success(draftService.resumeDraftRepairAdoption(request));
    }

    @PostMapping("/internal/review/archive")
    public CommonResult<String> saveReview(@RequestBody SaveDraftReviewRequest request) {
        return CommonResult.success(reviewArchive.save(request));
    }

    @GetMapping("/internal/review/approved")
    public CommonResult<ArchivedDraftReview> findApprovedDraftReview(@RequestParam("draftId") Integer draftId,
            @RequestParam("userId") Integer userId, @RequestParam("versionNo") Integer versionNo,
            @RequestParam("approvalId") String approvalId) {
        return CommonResult.success(reviewArchive.findApproved(draftId, userId, versionNo, approvalId));
    }

    @Operation(summary = "获取草稿详情")
    @GetMapping("/internal/detail")
    public CommonResult<DraftDetailDTO> detail(@RequestParam("draftId") Integer draftId) {
        return CommonResult.success(draftService.getDraftDetail(draftId));
    }

    @Operation(summary = "采用草稿版本")
    @PostMapping("/internal/version/adopt")
    public CommonResult<Void> adopt(@RequestBody DraftVersionAdoptRequest request) {
        draftService.adoptVersion(request);
        return CommonResult.success();
    }

    @GetMapping("/internal/version/current-confirmation")
    public CommonResult<Boolean> matchesCurrentConfirmation(@RequestParam("draftId") Integer draftId,
            @RequestParam("userId") Integer userId, @RequestParam("baseVersionNo") Integer baseVersionNo,
            @RequestParam("versionNo") Integer versionNo, @RequestParam("confirmationId") String confirmationId) {
        return CommonResult.success(
                draftService.matchesCurrentConfirmation(draftId, userId, baseVersionNo, versionNo, confirmationId));
    }
}
