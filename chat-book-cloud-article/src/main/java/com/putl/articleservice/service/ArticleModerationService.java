package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.ArticleModerationNotice;
import com.putl.articleservice.controller.vo.ArticleModerationReviewVO;
import com.putl.articleservice.controller.vo.ArticleModerationRevisionVO;
import com.putl.articleservice.controller.vo.ArticleReviewContentVO;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.exception.ArticleNotFoundException;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleModerationMapper;
import com.putl.articleservice.mapper.ArticleModerationRevisionMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.mapper.entity.ArticleInfoDO;
import com.putl.articleservice.mapper.entity.ArticleModerationDO;
import com.putl.articleservice.mapper.entity.ArticleModerationRevisionDO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleModerationService {
    private static final int NOTICE_LIMIT = 50;
    private final ArticleMapper articles;
    private final ArticleInfoMapper articleContents;
    private final ArticleModerationMapper moderations;
    private final ArticleModerationRevisionMapper revisions;
    private final ArticleListCacheService articleLists;
    private final DraftService workspaceDrafts;

    public record RevisionContent(String title, String summary, String content, String contentFormat) {}

    @Transactional
    public void suspend(List<Integer> articleIds, String reason) {
        if (articleIds == null || articleIds.isEmpty() || articleIds.size() > 100
                || articleIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new BusinessException(400, "请选择 1 至 100 篇有效文章");
        }
        if (reason == null || reason.isBlank() || reason.strip().length() > 500) {
            throw new BusinessException(400, "请输入 1 至 500 字的下架原因");
        }
        int operatorId = currentUserId();
        LocalDateTime now = LocalDateTime.now();
        for (Integer articleId : articleIds.stream().distinct().sorted().toList()) {
            ArticleDO article = lockArticle(articleId);
            if (!article.isPubliclyVisible()) {
                throw new BusinessException(409, "只能下架当前公开的文章，请刷新列表");
            }
            var moderation = new ArticleModerationDO();
            moderation.setArticleId(articleId);
            moderation.setAuthorId(article.getUserId());
            moderation.setArticleTitle(article.getTitle());
            moderation.setArticleUpdatedAt(article.getUpdateTime());
            moderation.setReason(reason.strip());
            moderation.setOperatorId(operatorId);
            moderation.setCreateTime(now);
            moderations.insert(moderation);
            setActiveModeration(articleId, moderation.getId());
        }
        evictPublicListsAfterCommit();
    }

    @Transactional
    public void restore(Integer articleId, Integer moderationId) {
        int operatorId = currentUserId();
        ArticleDO article = lockArticle(articleId);
        if (article.getStatus() != ArticleStatus.PUBLISHED && article.getStatus() != ArticleStatus.UNPUBLISHED) {
            throw new BusinessException(409, "当前处置已变化，请刷新列表");
        }
        var record = requireActiveModeration(article, moderationId);
        if (record.getReviewRequestedAt() != null) {
            throw new BusinessException(409, "这条处置已有复审申请，请从复审入口处理");
        }
        if (latestRevision(moderationId) != null) {
            throw new BusinessException(409, "这条处置已有修订稿，请从修订审核入口处理");
        }
        record.setRestoredBy(operatorId);
        record.setRestoredAt(LocalDateTime.now());
        saveModeration(record);
        setActiveModeration(articleId, null);
        evictPublicListsAfterCommit();
    }

    @Transactional
    public void requestReview(Integer articleId, Integer moderationId, String reason) {
        int authorId = currentUserId();
        if (articleId == null || articleId <= 0 || moderationId == null || moderationId <= 0) {
            throw new BusinessException(400, "请选择需要复审的文章处置");
        }
        var article = lockArticle(articleId);
        if (!article.getUserId().equals(authorId)) {
            throw new BusinessException(403, "只能为自己的文章申请复审");
        }
        if (article.getStatus() != ArticleStatus.PUBLISHED && article.getStatus() != ArticleStatus.UNPUBLISHED) {
            throw new BusinessException(409, "文章当前无法申请复审");
        }
        var record = requireActiveModeration(article, moderationId);
        if (record.getReviewRequestedAt() != null) {
            throw new BusinessException(409, "这条处置已申请过复审，请刷新查看进度");
        }
        if (isPending(latestRevision(moderationId))) {
            throw new BusinessException(409, "修订稿正在审核，请等待审核结果");
        }
        record.setReviewRequest(requireReviewReason(reason));
        record.setReviewRequestedAt(LocalDateTime.now());
        saveModeration(record);
    }

    @Transactional
    public ArticleReviewContentVO getReviewContent(Integer articleId, Integer moderationId) {
        requirePendingReview(lockArticle(articleId), moderationId);
        var content = articleContents.selectOne(Wrappers.<ArticleInfoDO>lambdaQuery()
                .eq(ArticleInfoDO::getArticleId, articleId));
        return content == null ? new ArticleReviewContentVO("", "HTML")
                : new ArticleReviewContentVO(content.getContent(), content.getContentFormat());
    }

    @Transactional
    public void decideReview(Integer articleId, Integer moderationId, Boolean approved, String reason) {
        int reviewerId = currentUserId();
        if (approved == null) {
            throw new BusinessException(400, "请选择复审结论");
        }
        var record = requirePendingReview(lockArticle(articleId), moderationId);
        LocalDateTime now = LocalDateTime.now();
        record.setReviewApproved(approved);
        record.setReviewReason(requireReviewReason(reason));
        record.setReviewerId(reviewerId);
        record.setReviewedAt(now);
        if (approved) {
            record.setRestoredBy(reviewerId);
            record.setRestoredAt(now);
        }
        saveModeration(record);
        if (!approved) {
            return;
        }
        setActiveModeration(articleId, null);
        evictPublicListsAfterCommit();
    }

    @Transactional
    public RevisionContent getRevisionBase(Integer articleId, Integer moderationId) {
        var article = lockOwnedArticleForRevision(articleId);
        requireActiveModeration(article, moderationId);
        var latest = latestRevision(moderationId);
        if (latest != null) {
            return revisionContent(latest);
        }
        var body = articleContents.selectOne(Wrappers.<ArticleInfoDO>lambdaQuery()
                .eq(ArticleInfoDO::getArticleId, articleId));
        return new RevisionContent(article.getTitle(), article.getAbstractText(), body == null ? "" : body.getContent(),
                body == null || !"MARKDOWN".equals(body.getContentFormat()) ? "HTML" : "MARKDOWN");
    }

    @Transactional
    public void submitRevision(Integer articleId, Integer moderationId, RevisionContent content, String reason) {
        var article = lockOwnedArticleForRevision(articleId);
        var record = requireActiveModeration(article, moderationId);
        if (record.getReviewRequestedAt() != null && record.getReviewedAt() == null) {
            throw new BusinessException(409, "原处置申诉正在处理，请等待结果");
        }
        if (isPending(latestRevision(moderationId))) {
            throw new BusinessException(409, "已有修订稿正在审核，请等待结果");
        }
        String title = content.title() == null ? "" : content.title().strip();
        String summary = Objects.toString(content.summary(), "").strip();
        if (title.isEmpty() || title.length() > 48 || summary.length() > 255 || content.content() == null
                || content.content().isBlank() || content.content().length() > 1_000_000
                || !("MARKDOWN".equals(content.contentFormat()) || "HTML".equals(content.contentFormat()))) {
            throw new BusinessException(400, "请检查标题、摘要、正文长度和正文格式");
        }
        var revision = new ArticleModerationRevisionDO();
        revision.setModerationId(moderationId);
        revision.setArticleId(articleId);
        revision.setAuthorId(article.getUserId());
        revision.setTitle(title);
        revision.setSummary(summary);
        revision.setContent(content.content());
        revision.setContentFormat(content.contentFormat());
        revision.setSubmissionReason(requireReviewReason(reason));
        revision.setSubmittedAt(LocalDateTime.now());
        revisions.insert(revision);
    }

    @Transactional
    public RevisionContent getRevisionForReview(Integer articleId, Integer moderationId, Integer revisionId) {
        return revisionContent(requirePendingRevision(lockArticle(articleId), moderationId, revisionId));
    }

    @Transactional
    public void decideRevision(Integer articleId, Integer moderationId, Integer revisionId, Boolean approved, String reason) {
        int reviewerId = currentUserId();
        if (approved == null) {
            throw new BusinessException(400, "请选择审核结论");
        }
        String reviewReason = requireReviewReason(reason);
        Integer draftId = null;
        Integer draftVersion = null;
        if (approved) {
            var article = articles.selectById(articleId);
            if (article != null && article.getStatus() != ArticleStatus.DELETED) {
                draftId = article.getWorkspaceDraftId();
                if (draftId != null) {
                    // Normal editor writes lock the workspace draft before the article.
                    draftVersion = workspaceDrafts.currentVersion(draftId);
                    workspaceDrafts.lockWorkspaceVersion(draftId, article.getUserId(), draftVersion);
                }
            }
        }
        var article = lockArticle(articleId);
        var revision = requirePendingRevision(article, moderationId, revisionId);
        var now = LocalDateTime.now();
        if (approved && article.getStatus() != ArticleStatus.DELETED) {
            if (!Objects.equals(draftId, article.getWorkspaceDraftId())) {
                throw new BusinessException(409, "文章关联的工作稿已变化，请重新审核");
            }
            if (draftId != null) {
                workspaceDrafts.saveEditorVersion(draftId, article.getUserId(), draftVersion,
                        revision.getTitle(), revision.getSummary(), revision.getContent());
            }
            applyRevision(article, revision, now);
        }
        int decided = revisions.update(Wrappers.<ArticleModerationRevisionDO>lambdaUpdate()
                .eq(ArticleModerationRevisionDO::getId, revisionId)
                .isNull(ArticleModerationRevisionDO::getReviewedAt)
                .set(ArticleModerationRevisionDO::getApproved, approved)
                .set(ArticleModerationRevisionDO::getReviewReason, reviewReason)
                .set(ArticleModerationRevisionDO::getReviewerId, reviewerId)
                .set(ArticleModerationRevisionDO::getReviewedAt, now));
        if (decided != 1) {
            throw new BusinessException(409, "修订稿已变化，请刷新列表");
        }
        if (approved) {
            var record = requireActiveModeration(article, moderationId);
            record.setRestoredBy(reviewerId);
            record.setRestoredAt(now);
            saveModeration(record);
            setActiveModeration(articleId, null);
            evictPublicListsAfterCommit();
        }
    }

    private void applyRevision(ArticleDO article, ArticleModerationRevisionDO revision, LocalDateTime now) {
        var content = articleContents.selectOne(Wrappers.<ArticleInfoDO>lambdaQuery()
                .eq(ArticleInfoDO::getArticleId, article.getId()));
        if (content == null) {
            articleContents.insert(ArticleInfoDO.builder().articleId(article.getId()).userId(article.getUserId())
                    .userName(article.getUserName()).title(revision.getTitle()).content(revision.getContent())
                    .contentFormat(revision.getContentFormat()).updateTime(now).build());
        } else {
            content.setTitle(revision.getTitle());
            content.setContent(revision.getContent());
            content.setContentFormat(revision.getContentFormat());
            content.setUpdateTime(now);
            articleContents.updateById(content);
        }
        articles.updateById(ArticleDO.builder().id(article.getId()).title(revision.getTitle())
                .abstractText(revision.getSummary()).updateTime(now).build());
    }

    public List<ArticleModerationNotice> getAuthorNotices() {
        int authorId = currentUserId();
        var suspensions = moderations.selectList(Wrappers.<ArticleModerationDO>lambdaQuery()
                .eq(ArticleModerationDO::getAuthorId, authorId)
                .orderByDesc(ArticleModerationDO::getCreateTime, ArticleModerationDO::getId)
                .last("LIMIT " + NOTICE_LIMIT));
        var restorations = moderations.selectList(Wrappers.<ArticleModerationDO>lambdaQuery()
                .eq(ArticleModerationDO::getAuthorId, authorId)
                .isNotNull(ArticleModerationDO::getRestoredAt)
                .isNull(ArticleModerationDO::getReviewedAt)
                .notInSql(ArticleModerationDO::getId, "SELECT moderation_id FROM article_moderation_revision WHERE approved = TRUE")
                .orderByDesc(ArticleModerationDO::getRestoredAt, ArticleModerationDO::getId)
                .last("LIMIT " + NOTICE_LIMIT));
        var reviews = moderations.selectList(Wrappers.<ArticleModerationDO>lambdaQuery()
                .eq(ArticleModerationDO::getAuthorId, authorId)
                .isNotNull(ArticleModerationDO::getReviewedAt)
                .orderByDesc(ArticleModerationDO::getReviewedAt, ArticleModerationDO::getId)
                .last("LIMIT " + NOTICE_LIMIT));
        var revisionDecisions = revisions.selectList(Wrappers.<ArticleModerationRevisionDO>lambdaQuery()
                .select(ArticleModerationRevisionDO::getId, ArticleModerationRevisionDO::getArticleId,
                        ArticleModerationRevisionDO::getTitle, ArticleModerationRevisionDO::getReviewReason,
                        ArticleModerationRevisionDO::getApproved, ArticleModerationRevisionDO::getReviewedAt)
                .eq(ArticleModerationRevisionDO::getAuthorId, authorId)
                .isNotNull(ArticleModerationRevisionDO::getReviewedAt)
                .orderByDesc(ArticleModerationRevisionDO::getReviewedAt, ArticleModerationRevisionDO::getId)
                .last("LIMIT " + NOTICE_LIMIT));
        return Stream.of(suspensions.stream().map(record -> notice(record, false)),
                        restorations.stream().map(record -> notice(record, true)),
                        reviews.stream().map(record -> new ArticleModerationNotice(record.getId(), record.getArticleId(),
                                record.getArticleTitle(), record.getReviewReason(),
                                Boolean.TRUE.equals(record.getReviewApproved()) ? "ARTICLE_REVIEW_APPROVED" : "ARTICLE_REVIEW_REJECTED",
                                record.getReviewedAt())),
                        revisionDecisions.stream().map(revision -> new ArticleModerationNotice(revision.getId(), revision.getArticleId(),
                                revision.getTitle(), revision.getReviewReason(),
                                Boolean.TRUE.equals(revision.getApproved()) ? "ARTICLE_REVISION_APPROVED" : "ARTICLE_REVISION_REJECTED",
                                revision.getReviewedAt())))
                .flatMap(Function.identity())
                .sorted(Comparator.comparing(ArticleModerationNotice::createTime)
                        .thenComparing(notice -> !"ARTICLE_SUSPENDED".equals(notice.actionType()))
                        .thenComparing(ArticleModerationNotice::id).reversed())
                .limit(NOTICE_LIMIT).toList();
    }

    public void addReasons(List<ArticleListVO> articles) {
        var ids = articles.stream().map(ArticleListVO::getModerationId).filter(id -> id != null).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        var reasons = moderations.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(ArticleModerationDO::getId, Function.identity()));
        var latestRevisions = revisions.findLatestSummaries(ids).stream()
                .collect(Collectors.toMap(ArticleModerationRevisionDO::getModerationId, Function.identity()));
        for (ArticleListVO article : articles) {
            var moderation = reasons.get(article.getModerationId());
            if (moderation != null && article.getId().equals(moderation.getArticleId())) {
                article.setModerationReason(moderation.getReason());
                article.setModeratedAt(moderation.getCreateTime());
                if (moderation.getReviewRequestedAt() != null) {
                    article.setModerationReview(new ArticleModerationReviewVO(moderation.getReviewRequest(),
                            moderation.getReviewRequestedAt(), moderation.getReviewApproved(),
                            moderation.getReviewReason(), moderation.getReviewedAt()));
                }
                var revision = latestRevisions.get(moderation.getId());
                if (revision != null) {
                    article.setModerationRevision(new ArticleModerationRevisionVO(revision.getId(), revision.getSubmissionReason(),
                            revision.getSubmittedAt(), revision.getApproved(), revision.getReviewReason(), revision.getReviewedAt()));
                }
            }
        }
    }

    private static ArticleModerationNotice notice(ArticleModerationDO record, boolean restored) {
        return new ArticleModerationNotice(record.getId(), record.getArticleId(), record.getArticleTitle(),
                restored ? null : record.getReason(), restored ? "ARTICLE_RESTORED" : "ARTICLE_SUSPENDED",
                restored ? record.getRestoredAt() : record.getCreateTime());
    }

    private ArticleDO lockArticle(Integer articleId) {
        var article = articles.selectOne(Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getId, articleId).last("FOR UPDATE"));
        if (article == null) {
            throw new ArticleNotFoundException(articleId);
        }
        return article;
    }

    private ArticleModerationDO requireActiveModeration(ArticleDO article, Integer moderationId) {
        if (moderationId != null && moderationId.equals(article.getModerationId())) {
            var record = moderations.selectOne(Wrappers.<ArticleModerationDO>lambdaQuery()
                    .eq(ArticleModerationDO::getId, moderationId).last("FOR UPDATE"));
            if (record != null && article.getId().equals(record.getArticleId()) && record.getRestoredAt() == null) {
                return record;
            }
        }
        throw new BusinessException(409, "当前处置已变化，请刷新列表");
    }

    private ArticleDO lockOwnedArticleForRevision(Integer articleId) {
        int owner = currentUserId();
        var article = lockArticle(articleId);
        if (!article.getUserId().equals(owner)) {
            throw new BusinessException(403, "只能修改自己的文章");
        }
        if (article.getStatus() != ArticleStatus.PUBLISHED && article.getStatus() != ArticleStatus.UNPUBLISHED) {
            throw new BusinessException(409, "文章当前无法提交修订");
        }
        return article;
    }

    private ArticleModerationRevisionDO latestRevision(Integer moderationId) {
        return revisions.selectOne(Wrappers.<ArticleModerationRevisionDO>lambdaQuery()
                .eq(ArticleModerationRevisionDO::getModerationId, moderationId)
                .orderByDesc(ArticleModerationRevisionDO::getId).last("LIMIT 1 FOR UPDATE"));
    }

    private ArticleModerationRevisionDO requirePendingRevision(ArticleDO article, Integer moderationId, Integer revisionId) {
        requireActiveModeration(article, moderationId);
        var revision = latestRevision(moderationId);
        if (!isPending(revision) || !revision.getArticleId().equals(article.getId()) || !revision.getId().equals(revisionId)) {
            throw new BusinessException(409, "这份修订稿已变化，请刷新列表");
        }
        return revision;
    }

    private static boolean isPending(ArticleModerationRevisionDO revision) {
        return revision != null && revision.getReviewedAt() == null;
    }

    private static RevisionContent revisionContent(ArticleModerationRevisionDO revision) {
        return new RevisionContent(revision.getTitle(), revision.getSummary(), revision.getContent(), revision.getContentFormat());
    }

    private ArticleModerationDO requirePendingReview(ArticleDO article, Integer moderationId) {
        var record = requireActiveModeration(article, moderationId);
        if (record.getReviewRequestedAt() == null || record.getReviewedAt() != null) {
            throw new BusinessException(409, "这条处置没有待处理的复审");
        }
        return record;
    }

    private void saveModeration(ArticleModerationDO record) {
        if (moderations.updateById(record) != 1) {
            throw new BusinessException(409, "当前处置已变化，请刷新列表");
        }
    }

    private static String requireReviewReason(String reason) {
        if (reason == null || reason.isBlank() || reason.strip().length() > 500) {
            throw new BusinessException(400, "请输入 1 至 500 字的复审说明");
        }
        return reason.strip();
    }

    private void setActiveModeration(Integer articleId, Integer moderationId) {
        int updated = articles.update(Wrappers.<ArticleDO>lambdaUpdate().eq(ArticleDO::getId, articleId)
                .set(ArticleDO::getModerationId, moderationId));
        if (updated != 1) {
            throw new BusinessException(409, "文章状态已变化，请刷新列表");
        }
    }

    private void evictPublicListsAfterCommit() {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    articleLists.evictNewCache();
                    articleLists.evictHotCache();
                } catch (RuntimeException e) {
                    log.warn("文章治理状态已保存，公开列表缓存清理失败", e);
                }
            }
        });
    }

    private static int currentUserId() {
        String userId = UserContext.getUserId();
        if (userId == null) {
            throw new AuthenticationException("请先登录");
        }
        return Integer.parseInt(userId);
    }
}
