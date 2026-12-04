package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.mapper.ArticleDraftRepairRunMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleDraftRepairRunDO;
import com.putl.articleservice.model.book.BookChapterEvidence;
import com.putl.articleservice.model.book.BookChapterEvidence.Claim;
import com.putl.articleservice.model.book.BookChapterEvidence.Quote;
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

    public BookEvidenceTrace(ArticleDraftRepairRunMapper repairs) {
        this.repairs = repairs;
    }

    List<BookChapterEvidence> capture(List<Chapter> adoptedChapters, Map<Integer, ArticleDraftDO> ownedDrafts) {
        if (adoptedChapters.isEmpty()) {
            return List.of();
        }
        var keys = adoptedChapters.stream().map(chapter -> new DraftVersion(chapter.draftId(), chapter.versionNo()))
                .collect(Collectors.toSet());
        var candidates = repairs.selectList(Wrappers.<ArticleDraftRepairRunDO>lambdaQuery()
                .in(ArticleDraftRepairRunDO::getDraftId, keys.stream().map(DraftVersion::draftId).distinct().toList())
                .in(ArticleDraftRepairRunDO::getCandidateVersionNo, keys.stream().map(DraftVersion::versionNo).distinct().toList())
                .isNotNull(ArticleDraftRepairRunDO::getResultJson));
        var byVersion = candidates.stream().filter(run -> keys.contains(version(run)))
                .collect(Collectors.toMap(this::version, Function.identity()));

        return adoptedChapters.stream()
                .map(chapter -> trace(chapter, ownedDrafts.get(chapter.draftId()).getContent(),
                        byVersion.get(new DraftVersion(chapter.draftId(), chapter.versionNo()))))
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
        var review = result.review();
        var input = JsonUtil.parseObject(run.getInputJson(), SavedInput.class);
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
        return claims.isEmpty() ? null : new BookChapterEvidence(chapter.chapterId(), chapter.draftId(), chapter.versionNo(),
                run.getOperationId(), review.ruleVersion(), review.evidenceFingerprint(), claims);
    }

    private boolean traceable(String markdown, SavedFinding finding, List<Excerpt> excerpts) {
        return finding != null && "SUPPORTED".equals(finding.status()) && StringUtils.hasText(finding.claim())
                && finding.startOffset() >= 0 && finding.endOffset() > finding.startOffset()
                && finding.endOffset() <= markdown.length()
                && finding.claim().equals(markdown.substring(finding.startOffset(), finding.endOffset()))
                && finding.evidence() != null && !finding.evidence().isEmpty()
                && finding.evidence().stream().allMatch(quote -> quotedFrom(quote, excerpts));
    }

    private boolean quotedFrom(Quote quote, List<Excerpt> excerpts) {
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

    // 修复记录的 JSON 由 Agent 写入，只读取书稿追溯需要的字段。
    private record SavedInput(String evidenceFingerprint, List<Excerpt> evidence) {
    }

    private record Excerpt(String sourceId, String version, String locator, String excerpt) {
    }

    private record SavedResult(String operationId, Integer draftId, Integer baseVersionNo, String content, String status,
                               SavedReview review) {
    }

    private record SavedReview(String ruleVersion, String evidenceFingerprint, List<SavedFinding> findings) {
    }

    private record SavedFinding(int startOffset, int endOffset, String claim, String status, String explanation,
                                List<Quote> evidence) {
    }
}
