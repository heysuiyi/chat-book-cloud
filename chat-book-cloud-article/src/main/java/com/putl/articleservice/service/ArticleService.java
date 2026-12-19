package com.putl.articleservice.service;

import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticlePage;
import com.putl.articleservice.controller.vo.ArticleCommandResult;
import com.putl.articleservice.controller.vo.ArticleReviewContentVO;
import com.putl.articleservice.controller.vo.ArticleReviewResultVO;
import com.putl.articleservice.controller.vo.ArticleVO;
import com.putl.articleservice.enums.ArticleReviewAction;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.utils.PageResult;

import java.util.List;

/**
 * 文章基础功能
 * - 文章详情
 * - 文章增删改查
 *
 * @since 2025-01-13 20:46:01
 */
public interface ArticleService {
    String changeWorkspaceArticle(com.putl.articleservice.api.dto.WorkspaceArticleCommand command);

    String findPublicationReceipt(Integer articleId, Integer draftId, Integer userId, Integer version, String approvalId,
                                  com.putl.articleservice.api.dto.WorkspaceArticleCommand.Action action);

    DraftDetailDTO getWorkspaceArticle(Integer userId, Integer articleId);

    WorkspaceArticlePage pageWorkspaceArticles(Integer userId, Integer pageNo, Integer pageSize, String keyword,
                                              List<Integer> matchingArticleIds);

    void transitionOwnedArticle(Integer articleId, boolean deleteDraft);

    void republishOwnedArticle(Integer articleId);

    ArticleVO getArticleInfo(Integer articleId);

    ArticleVO getArticleDetail(Integer articleId);

    ArticleReviewContentVO getReviewContent(Integer articleId);

    ArticleCommandResult saveDraft(ArticleVO articleVO);

    /** 画布打开时传入当前版本，未建版本的旧文传 0。仅从侧栏操作时可省略版本。 */
    ArticleCommandResult renameArticle(Integer articleId, String title, String originalTitle, Integer currentVersionNo);

    ArticleCommandResult publish(ArticleVO articleVO);

    PageResult<ArticleVO> queryPage(Integer pageNum, Integer pageSize);

    void addArticle(ArticleVO articleVO);

    void updateArticle(ArticleVO articleVO);

    void deleteArticle(Integer articleId);

    void deleteArticleBatch(Integer[] articleIds);

    void updateArticleStatus(Integer articleId, ArticleStatus status);

    ArticleReviewResultVO approveArticle(Integer articleId);

    ArticleReviewResultVO rejectArticle(Integer articleId, String reason);

    List<ArticleReviewResultVO> batchReviewArticles(List<Integer> articleIds, ArticleReviewAction action, String reason);

    /** 查询文章总数 */
    Long count();

    /** 查询待审核文章总数 */
    Long countPendingReview();
}

