package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.api.dto.ArchivedDraftReview;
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
        var draft = lockOwnedDraft(request.draftId(), request.userId());
        if (draft == null || !Objects.equals(draft.getCurrentVersionNo(), request.versionNo())) {
            throw new IllegalArgumentException("草稿不可访问或版本已变化，请重新审稿");
        }
        if (BookEvidenceTrace.archivedReview(draft, request.inputJson(), request.reportJson()) == null) {
            throw new IllegalArgumentException("审稿报告与当前草稿不匹配，或缺少可追溯引文");
        }
        var existing = lockArchive(request.draftId(), request.versionNo());
        boolean sameReport = existing != null && Objects.equals(existing.getInputJson(), request.inputJson())
                && Objects.equals(existing.getReportJson(), request.reportJson());
        String approvalId = request.approvalId() == null ? null : UUID.fromString(request.approvalId()).toString();
        if (approvalId != null) {
            String recorded = reviews.findApprovalReviewId(request.draftId(), request.versionNo(), approvalId);
            if (recorded != null) {
                if (!sameReport || !recorded.equals(existing.getReviewId())) {
                    throw new IllegalArgumentException("该审批已归档，请核对原审稿回执");
                }
                return recorded;
            }
        }
        String reviewId = sameReport ? existing.getReviewId() : writeArchive(request, existing);
        if (approvalId != null) {
            // 审批与归档一起提交，关联的归档被替换后不能误用新报告恢复旧审批。
            reviews.recordApproval(request.draftId(), request.versionNo(), approvalId, reviewId);
        }
        return reviewId;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ArchivedDraftReview findApproved(Integer draftId, Integer userId, Integer versionNo, String approvalId) {
        var draft = lockOwnedDraft(draftId, userId);
        if (draft == null || !Objects.equals(draft.getCurrentVersionNo(), versionNo)) {
            return null;
        }
        var existing = lockArchive(draftId, versionNo);
        String reviewId = reviews.findApprovalReviewId(draftId, versionNo, UUID.fromString(approvalId).toString());
        return existing != null && existing.getReviewId().equals(reviewId)
                ? new ArchivedDraftReview(reviewId, existing.getReportJson()) : null;
    }

    private ArticleDraftDO lockOwnedDraft(Integer draftId, Integer userId) {
        return drafts.selectOne(Wrappers.<ArticleDraftDO>lambdaQuery()
                .eq(ArticleDraftDO::getId, draftId).eq(ArticleDraftDO::getUserId, userId).last("FOR UPDATE"));
    }

    private ArticleDraftReviewDO lockArchive(Integer draftId, Integer versionNo) {
        return reviews.selectOne(Wrappers.<ArticleDraftReviewDO>lambdaQuery()
                .eq(ArticleDraftReviewDO::getDraftId, draftId).eq(ArticleDraftReviewDO::getVersionNo, versionNo).last("FOR UPDATE"));
    }

    private String writeArchive(SaveDraftReviewRequest request, ArticleDraftReviewDO existing) {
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
