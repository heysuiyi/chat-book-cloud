package com.putl.articleservice.api.fallback;

import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.api.dto.WorkspaceArticlePage;
import com.putl.articleservice.api.dto.ArchivedDraftReview;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.ArticleListVO;
import com.putl.articleservice.api.dto.ArticleVO;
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
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
public class ArticleClientFallback implements FallbackFactory<ArticleClient> {

    @Override
    public ArticleClient create(Throwable cause) {
        log.error("[ArticleClient] Call failed, fallback enabled.", cause);

        return new ArticleClient() {
            @Override
            public CommonResult<ArticleVO> queryArticle(Integer id) {
                log.warn("[ArticleClient] queryArticle fallback, articleId: {}", id);
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<List<ArticleListVO>> selectIds(List<Integer> ids) {
                log.warn("[ArticleClient] selectIds fallback, articleIds: {}", ids);
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<Long> queryCount() {
                log.warn("[ArticleClient] queryCount fallback");
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<Long> queryPendingReviewCount() {
                log.warn("[ArticleClient] queryPendingReviewCount fallback");
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<CreateDraftResponse> createDraft(CreateDraftRequest request) {
                log.warn("[ArticleClient] createDraft fallback, request: {}", request);
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<CreateDraftResponse> createDraftVersion(CreateDraftVersionRequest request) {
                log.warn("[ArticleClient] createDraftVersion fallback, request: {}", request);
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<DraftRepairRunResult> startDraftRepair(StartDraftRepairRequest request) {
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<DraftRepairRunResult> finishDraftRepair(FinishDraftRepairRequest request) {
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<String> saveDraftReview(SaveDraftReviewRequest request) {
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<DraftDetailDTO> getDraftDetail(Integer draftId) {
                log.warn("[ArticleClient] getDraftDetail fallback, draftId: {}", draftId);
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<Void> adoptDraftVersion(DraftVersionAdoptRequest request) {
                log.warn("[ArticleClient] adoptDraftVersion fallback, request: {}", request);
                return CommonResult.error(500, "Article service unavailable");
            }

            @Override
            public CommonResult<DraftRepairRunResult> findCompletedDraftRepair(Integer draftId, Integer userId,
                    Integer baseVersionNo, String operationId) {
                return CommonResult.error(503, "文章服务暂不可用");
            }

            @Override
            public CommonResult<DraftRepairRunResult> resumeDraftRepairAdoption(ResumeDraftRepairRequest request) {
                return CommonResult.error(503, "文章服务暂不可用");
            }

            @Override
            public CommonResult<ArchivedDraftReview> findApprovedDraftReview(Integer draftId, Integer userId,
                    Integer versionNo, String approvalId) {
                return CommonResult.error(503, "文章服务暂不可用");
            }

            @Override
            public CommonResult<Boolean> matchesCurrentConfirmation(Integer draftId, Integer userId,
                    Integer baseVersionNo, Integer versionNo, String confirmationId) {
                return CommonResult.error(503, "文章服务暂不可用");
            }

            @Override
            public CommonResult<String> changeWorkspaceArticle(com.putl.articleservice.api.dto.WorkspaceArticleCommand command) {
                return CommonResult.error(503, "文章服务暂不可用");
            }

            @Override
            public CommonResult<String> findPublicationReceipt(Integer articleId, Integer draftId, Integer userId,
                    Integer version, String approvalId, WorkspaceArticleCommand.Action action) {
                return CommonResult.error(503, "文章服务暂不可用");
            }

            @Override
            public CommonResult<DraftDetailDTO> getWorkspaceArticle(Integer userId, Integer articleId) {
                return CommonResult.error(503, "文章服务暂不可用");
            }

            @Override
            public CommonResult<WorkspaceArticlePage> pageWorkspaceArticles(Integer userId, Integer pageNo,
                    Integer pageSize, String keyword, List<Integer> matchingArticleIds) {
                return CommonResult.error(503, "文章服务暂不可用");
            }

            @Override
            public CommonResult<Void> evictHotPageCache() {
                log.warn("[ArticleClient] evictHotPageCache fallback");
                return CommonResult.error(500, "Article service unavailable");
            }
        };
    }
}
