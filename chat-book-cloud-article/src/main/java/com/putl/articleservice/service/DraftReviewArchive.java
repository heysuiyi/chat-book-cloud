package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.api.dto.SaveDraftReviewRequest;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.ArticleDraftReviewMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleDraftReviewDO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class DraftReviewArchive {
    private final ArticleDraftMapper drafts;
    private final ArticleDraftReviewMapper reviews;

    public DraftReviewArchive(ArticleDraftMapper drafts, ArticleDraftReviewMapper reviews) {
        this.drafts = drafts;
        this.reviews = reviews;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public String save(SaveDraftReviewRequest request) {
        if (request == null || request.draftId() == null || request.userId() == null
                || request.versionNo() == null || request.versionNo() <= 0) {
            throw new IllegalArgumentException("请提供草稿、作者和审稿版本");
        }
        var draft = drafts.selectOne(Wrappers.<ArticleDraftDO>lambdaQuery()
                .eq(ArticleDraftDO::getId, request.draftId()).eq(ArticleDraftDO::getUserId, request.userId())
                .last("FOR UPDATE"));
        if (draft == null || !Objects.equals(draft.getCurrentVersionNo(), request.versionNo())) {
            throw new IllegalArgumentException("草稿不可访问或版本已变化，请重新审稿");
        }
        if (BookEvidenceTrace.archivedReview(draft, request.inputJson(), request.reportJson()) == null) {
            throw new IllegalArgumentException("审稿报告与当前草稿不匹配，或缺少可追溯引文");
        }
        var existing = reviews.selectOne(Wrappers.<ArticleDraftReviewDO>lambdaQuery()
                .eq(ArticleDraftReviewDO::getDraftId, request.draftId())
                .eq(ArticleDraftReviewDO::getVersionNo, request.versionNo()).last("FOR UPDATE"));
        if (existing != null && Objects.equals(existing.getInputJson(), request.inputJson())
                && Objects.equals(existing.getReportJson(), request.reportJson())) {
            return existing.getReviewId();
        }
        var saved = new ArticleDraftReviewDO();
        saved.setDraftId(request.draftId());
        saved.setVersionNo(request.versionNo());
        saved.setReviewId(UUID.randomUUID().toString());
        saved.setInputJson(request.inputJson());
        saved.setReportJson(request.reportJson());
        if (existing != null) {
            saved.setId(existing.getId());
        }
        int changed = existing == null ? reviews.insert(saved) : reviews.updateById(saved);
        if (changed != 1) {
            throw new IllegalStateException("审稿依据保存失败");
        }
        return saved.getReviewId();
    }
}
