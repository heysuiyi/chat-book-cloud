package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.ArticleModerationNotice;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.exception.ArticleNotFoundException;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ArticleModerationMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.mapper.entity.ArticleModerationDO;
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
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleModerationService {
    private static final int NOTICE_LIMIT = 50;
    private final ArticleMapper articles;
    private final ArticleModerationMapper moderations;
    private final ArticleListCacheService articleLists;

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
        if (moderationId == null || !moderationId.equals(article.getModerationId())
                || (article.getStatus() != ArticleStatus.PUBLISHED && article.getStatus() != ArticleStatus.UNPUBLISHED)) {
            throw new BusinessException(409, "当前处置已变化，请刷新列表");
        }
        int updated = moderations.update(Wrappers.<ArticleModerationDO>lambdaUpdate()
                .eq(ArticleModerationDO::getId, moderationId)
                .eq(ArticleModerationDO::getArticleId, articleId)
                .isNull(ArticleModerationDO::getRestoredAt)
                .set(ArticleModerationDO::getRestoredBy, operatorId)
                .set(ArticleModerationDO::getRestoredAt, LocalDateTime.now()));
        if (updated != 1) {
            throw new BusinessException(409, "当前处置已变化，请刷新列表");
        }
        setActiveModeration(articleId, null);
        evictPublicListsAfterCommit();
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
                .orderByDesc(ArticleModerationDO::getRestoredAt, ArticleModerationDO::getId)
                .last("LIMIT " + NOTICE_LIMIT));
        return Stream.concat(suspensions.stream().map(record -> notice(record, false)),
                        restorations.stream().map(record -> notice(record, true)))
                .sorted(Comparator.comparing(ArticleModerationNotice::createTime)
                        .thenComparing(ArticleModerationNotice::id)
                        .thenComparing(notice -> "ARTICLE_RESTORED".equals(notice.actionType())).reversed())
                .limit(NOTICE_LIMIT).toList();
    }

    public void addReasons(List<ArticleListVO> articles) {
        var ids = articles.stream().map(ArticleListVO::getModerationId).filter(id -> id != null).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        var reasons = moderations.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(ArticleModerationDO::getId, Function.identity()));
        for (ArticleListVO article : articles) {
            var moderation = reasons.get(article.getModerationId());
            if (moderation != null && article.getId().equals(moderation.getArticleId())) {
                article.setModerationReason(moderation.getReason());
                article.setModeratedAt(moderation.getCreateTime());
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
