package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.mapper.ArticleDraftRepairRunMapper;
import com.putl.articleservice.mapper.ArticleDraftReviewMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleDraftRepairRunDO;
import com.putl.articleservice.mapper.entity.ArticleDraftReviewDO;
import com.putl.articleservice.model.book.BookChapterEvidence;
import com.putl.articleservice.model.book.BookChapterEvidence.Claim;
import com.putl.articleservice.model.book.BookChapterEvidence.Quote;
import com.putl.articleservice.model.book.BookChapterEvidence.Origin;
import com.putl.articleservice.model.book.BookManuscript.Chapter;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class BookEvidenceTrace {

    private final ArticleDraftRepairRunMapper repairs;
    private final ArticleDraftReviewMapper reviews;

    public BookEvidenceTrace(ArticleDraftRepairRunMapper repairs, ArticleDraftReviewMapper reviews) {
        this.repairs = repairs;
        this.reviews = reviews;
    }

    List<BookChapterEvidence> capture(List<Chapter> adoptedChapters, Map<Integer, ArticleDraftDO> ownedDrafts) {
        if (adoptedChapters.isEmpty()) {
            return List.of();
        }
        var keys = adoptedChapters.stream().map(chapter -> new DraftVersion(chapter.draftId(), chapter.versionNo()))
                .collect(Collectors.toSet());
        var draftIds = keys.stream().map(DraftVersion::draftId).distinct().toList();
        var versionNos = keys.stream().map(DraftVersion::versionNo).distinct().toList();
        var byReview = reviews.selectList(Wrappers.<ArticleDraftReviewDO>lambdaQuery()
                .in(ArticleDraftReviewDO::getDraftId, draftIds).in(ArticleDraftReviewDO::getVersionNo, versionNos))
                .stream().filter(review -> keys.contains(new DraftVersion(review.getDraftId(), review.getVersionNo())))
                .collect(Collectors.toMap(review -> new DraftVersion(review.getDraftId(), review.getVersionNo()), Function.identity()));
        var candidates = repairs.selectList(Wrappers.<ArticleDraftRepairRunDO>lambdaQuery()
                .in(ArticleDraftRepairRunDO::getDraftId, draftIds)
                .in(ArticleDraftRepairRunDO::getCandidateVersionNo, versionNos)
                .isNotNull(ArticleDraftRepairRunDO::getResultJson));
        var byVersion = candidates.stream().filter(run -> keys.contains(version(run)))
                .collect(Collectors.toMap(this::version, Function.identity()));

        return adoptedChapters.stream()
                .map(chapter -> {
                    var key = new DraftVersion(chapter.draftId(), chapter.versionNo());
                    var archived = byReview.get(key);
                    var draft = ownedDrafts.get(chapter.draftId());
                    var recorded = archived == null ? null : archivedReview(draft, archived.getInputJson(), archived.getReportJson());
                    if (recorded != null) {
                        return evidence(chapter, archived.getReviewId(), recorded, Origin.REVIEW);
                    }
                    return trace(chapter, draft.getContent(), byVersion.get(key));
                })
                .filter(Objects::nonNull)
                .toList();
    }

    private BookChapterEvidence trace(Chapter chapter, String markdown, ArticleDraftRepairRunDO run) {
        if (run == null || !StringUtils.hasText(run.getOperationId())) {
            return null;
        }
        var result = JsonUtil.parseObject(run.getResultJson(), SavedResult.class);
        if (result == null || !"VERIFIED".equals(result.status()) || !markdown.equals(result.content())
                || !run.getOperationId().equals(result.operationId())
                || !Objects.equals(run.getDraftId(), result.draftId())
                || !Objects.equals(run.getBaseVersionNo(), result.baseVersionNo())) {
            return null;
        }
        var review = verifiedReview(markdown, run.getInputJson(), result.review());
        return review == null ? null : evidence(chapter, run.getOperationId(), review, Origin.REPAIR);
    }

    static VerifiedReview archivedReview(ArticleDraftDO draft, String inputJson, String reportJson) {
        var report = JsonUtil.parseObject(reportJson, SavedReview.class);
        if (report == null || !Objects.equals(draft.getId(), report.draftId())
                || !Objects.equals(draft.getCurrentVersionNo(), report.baseVersionNo()) || draft.getContent() == null) {
            return null;
        }
        return verifiedReview(draft.getContent(), inputJson, report);
    }

    private static VerifiedReview verifiedReview(String markdown, String inputJson, SavedReview review) {
        var input = JsonUtil.parseObject(inputJson, SavedInput.class);
        if (review == null || review.findings() == null || input == null || input.evidence() == null
                || !StringUtils.hasText(review.ruleVersion()) || !StringUtils.hasText(review.evidenceFingerprint())
                || !review.evidenceFingerprint().equals(input.evidenceFingerprint())) {
            return null;
        }
        var claims = review.findings().stream()
                .filter(finding -> traceable(markdown, finding, input.evidence()))
                .map(finding -> new Claim(finding.startOffset(), finding.endOffset(), finding.claim(),
                        finding.explanation(), List.copyOf(finding.evidence())))
                .toList();
        return claims.isEmpty() ? null : new VerifiedReview(review.ruleVersion(), review.evidenceFingerprint(), claims);
    }

    private BookChapterEvidence evidence(Chapter chapter, String operationId, VerifiedReview review, Origin origin) {
        return new BookChapterEvidence(chapter.chapterId(), chapter.draftId(), chapter.versionNo(), operationId,
                review.ruleVersion(), review.fingerprint(), review.claims(), origin);
    }

    private static boolean traceable(String markdown, SavedFinding finding, List<Excerpt> excerpts) {
        return finding != null && "SUPPORTED".equals(finding.status()) && StringUtils.hasText(finding.claim())
                && finding.startOffset() >= 0 && finding.endOffset() > finding.startOffset()
                && finding.endOffset() <= markdown.length()
                && finding.claim().equals(markdown.substring(finding.startOffset(), finding.endOffset()))
                && finding.evidence() != null && !finding.evidence().isEmpty()
                && finding.evidence().stream().allMatch(quote -> quotedFrom(quote, excerpts));
    }

    private static boolean quotedFrom(Quote quote, List<Excerpt> excerpts) {
        return quote != null && StringUtils.hasText(quote.sourceId()) && StringUtils.hasText(quote.version())
                && StringUtils.hasText(quote.quote()) && excerpts.stream().anyMatch(excerpt -> excerpt != null
                        && quote.sourceId().equals(excerpt.sourceId()) && quote.version().equals(excerpt.version())
                        && Objects.equals(quote.locator(), excerpt.locator())
                        && excerpt.excerpt() != null && excerpt.excerpt().contains(quote.quote()));
    }

    private DraftVersion version(ArticleDraftRepairRunDO run) {
        return new DraftVersion(run.getDraftId(), run.getCandidateVersionNo());
    }

    private record DraftVersion(Integer draftId, Integer versionNo) {
    }

    record VerifiedReview(String ruleVersion, String fingerprint, List<Claim> claims) {
    }

    // 修复记录的 JSON 由 Agent 写入，只读取书稿追溯需要的字段。
    private record SavedInput(String evidenceFingerprint, List<Excerpt> evidence) {
    }

    private record Excerpt(String sourceId, String version, String locator, String excerpt) {
    }

    private record SavedResult(String operationId, Integer draftId, Integer baseVersionNo, String content, String status,
                               SavedReview review) {
    }

    private record SavedReview(Integer draftId, Integer baseVersionNo, String ruleVersion, String evidenceFingerprint,
                               List<SavedFinding> findings) {
    }

    private record SavedFinding(int startOffset, int endOffset, String claim, String status, String explanation,
                                List<Quote> evidence) {
    }
}
