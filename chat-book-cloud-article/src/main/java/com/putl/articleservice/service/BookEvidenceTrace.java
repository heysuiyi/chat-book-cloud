package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.mapper.ArticleDraftRepairRunMapper;
import com.putl.articleservice.mapper.ArticleDraftReviewMapper;
import com.putl.articleservice.mapper.ArticleDraftVersionMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleDraftRepairRunDO;
import com.putl.articleservice.mapper.entity.ArticleDraftReviewDO;
import com.putl.articleservice.mapper.entity.ArticleDraftVersionDO;
import com.putl.articleservice.model.book.BookChapterEvidence;
import com.putl.articleservice.model.book.BookChapterEvidence.Claim;
import com.putl.articleservice.model.book.BookChapterEvidence.Quote;
import com.putl.articleservice.model.book.BookChapterEvidence.Origin;
import com.putl.articleservice.model.book.BookManuscript.Chapter;
import com.putl.articleservice.model.book.BookManuscriptCheck.Code;
import com.putl.articleservice.model.book.BookManuscriptCheck.Issue;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class BookEvidenceTrace {

    private final ArticleDraftRepairRunMapper repairs;
    private final ArticleDraftReviewMapper reviews;
    private final ArticleDraftVersionMapper versions;

    public BookEvidenceTrace(ArticleDraftRepairRunMapper repairs, ArticleDraftReviewMapper reviews,
                             ArticleDraftVersionMapper versions) {
        this.repairs = repairs;
        this.reviews = reviews;
        this.versions = versions;
    }

    List<BookChapterEvidence> capture(List<Chapter> adopted, Map<Integer, ArticleDraftDO> drafts, List<Issue> issues) {
        if (adopted.isEmpty()) {
            return List.of();
        }
        var currentRows = loadReviews(adopted.stream().map(this::version).collect(Collectors.toSet()));
        var current = adopted.stream().map(this::version).distinct().collect(Collectors.toMap(
                Function.identity(), key -> Optional.ofNullable(currentRows.find(drafts.get(key.draftId()), key))));
        var unresolved = adopted.stream().filter(chapter -> chapter.versionNo() > 1)
                .filter(chapter -> current.get(version(chapter)).isEmpty()).toList();
        var previous = previousReviews(unresolved);
        List<BookChapterEvidence> evidence = new ArrayList<>();
        for (Chapter chapter : adopted) {
            var key = version(chapter);
            var draft = drafts.get(chapter.draftId());
            var review = current.get(key).orElse(null);
            var prior = previous.get(key);
            if (review != null) {
                if (!review.details().claims().isEmpty()) {
                    evidence.add(evidence(chapter, key.versionNo(), review));
                }
            } else if (prior != null && (prior.review() == null || !prior.review().details().claims().isEmpty())) {
                if (prior.review() != null && sameManuscript(draft, prior.version())) {
                    evidence.add(evidence(chapter, prior.version().getVersionNo(), prior.review()));
                } else {
                    issues.add(new Issue(Code.EVIDENCE_REVIEW_REQUIRED, chapter.chapterId(), key.draftId().toString(),
                            prior.version().getVersionNo().toString(), key.versionNo().toString()));
                }
            }
        }
        return List.copyOf(evidence);
    }

    private Map<DraftVersion, PreviousReview> previousReviews(List<Chapter> chapters) {
        if (chapters.isEmpty()) {
            return Map.of();
        }
        var draftIds = chapters.stream().map(Chapter::draftId).distinct().toList();
        var history = versions.selectList(Wrappers.<ArticleDraftVersionDO>lambdaQuery()
                        .select(ArticleDraftVersionDO::getId, ArticleDraftVersionDO::getDraftId, ArticleDraftVersionDO::getVersionNo,
                                ArticleDraftVersionDO::getBaseVersionNo)
                        .in(ArticleDraftVersionDO::getDraftId, draftIds))
                .stream().collect(Collectors.toMap(this::version, Function.identity()));
        Set<DraftVersion> reviewed = new HashSet<>();
        reviews.selectList(Wrappers.<ArticleDraftReviewDO>lambdaQuery()
                        .select(ArticleDraftReviewDO::getDraftId, ArticleDraftReviewDO::getVersionNo)
                        .in(ArticleDraftReviewDO::getDraftId, draftIds))
                .forEach(review -> reviewed.add(version(review)));
        repairs.selectList(Wrappers.<ArticleDraftRepairRunDO>lambdaQuery()
                        .select(ArticleDraftRepairRunDO::getDraftId, ArticleDraftRepairRunDO::getCandidateVersionNo)
                        .in(ArticleDraftRepairRunDO::getDraftId, draftIds)
                        .isNotNull(ArticleDraftRepairRunDO::getCandidateVersionNo)
                        .isNotNull(ArticleDraftRepairRunDO::getResultJson))
                .forEach(repair -> reviewed.add(version(repair)));

        var ancestors = chapters.stream().map(this::version).distinct()
                .map(key -> Map.entry(key, nearestReviewed(key, history, reviewed)))
                .filter(entry -> !entry.getKey().equals(entry.getValue()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        if (ancestors.isEmpty()) {
            return Map.of();
        }
        var keys = new HashSet<>(ancestors.values());
        var reviewRows = loadReviews(keys);
        var originalVersions = versions.selectBatchIds(keys.stream().map(history::get).map(ArticleDraftVersionDO::getId).toList())
                .stream().collect(Collectors.toMap(this::version, Function.identity()));
        return ancestors.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> {
            var key = entry.getValue();
            var original = originalVersions.get(key);
            var snapshot = ArticleDraftDO.builder().id(key.draftId()).currentVersionNo(key.versionNo())
                    .content(original.getContent()).build();
            return new PreviousReview(original, reviewRows.find(snapshot, key));
        }));
    }

    private DraftVersion nearestReviewed(DraftVersion key, Map<DraftVersion, ArticleDraftVersionDO> history,
                                         Set<DraftVersion> reviewed) {
        var cursor = key;
        var row = history.get(cursor);
        while (row != null && row.getBaseVersionNo() != null && row.getBaseVersionNo() < cursor.versionNo()) {
            cursor = new DraftVersion(key.draftId(), row.getBaseVersionNo());
            if (history.containsKey(cursor) && reviewed.contains(cursor)) {
                return cursor;
            }
            row = history.get(cursor);
        }
        return key;
    }

    private boolean sameManuscript(ArticleDraftDO draft, ArticleDraftVersionDO previous) {
        return Objects.equals(draft.getTitle(), previous.getTitle())
                && Objects.equals(draft.getSummary(), previous.getSummary())
                && Objects.equals(draft.getContent(), previous.getContent());
    }

    private ReviewRows loadReviews(Set<DraftVersion> keys) {
        var draftIds = keys.stream().map(DraftVersion::draftId).distinct().toList();
        var versionNos = keys.stream().map(DraftVersion::versionNo).distinct().toList();
        var byReview = reviews.selectList(Wrappers.<ArticleDraftReviewDO>lambdaQuery()
                        .in(ArticleDraftReviewDO::getDraftId, draftIds).in(ArticleDraftReviewDO::getVersionNo, versionNos))
                .stream().filter(review -> keys.contains(version(review)))
                .collect(Collectors.toMap(this::version, Function.identity()));
        var byRepair = repairs.selectList(Wrappers.<ArticleDraftRepairRunDO>lambdaQuery()
                        .in(ArticleDraftRepairRunDO::getDraftId, draftIds)
                        .in(ArticleDraftRepairRunDO::getCandidateVersionNo, versionNos)
                        .isNotNull(ArticleDraftRepairRunDO::getResultJson))
                .stream().filter(run -> keys.contains(version(run)))
                .collect(Collectors.toMap(this::version, Function.identity()));
        return new ReviewRows(byReview, byRepair);
    }

    private record ReviewRows(Map<DraftVersion, ArticleDraftReviewDO> reviews,
                              Map<DraftVersion, ArticleDraftRepairRunDO> repairs) {
        private RecordedReview find(ArticleDraftDO draft, DraftVersion key) {
            var archived = reviews.get(key);
            var recorded = archived == null ? null : archivedReview(draft, archived.getInputJson(), archived.getReportJson());
            return recorded != null ? new RecordedReview(archived.getReviewId(), recorded, Origin.REVIEW)
                    : repairReview(draft.getContent(), repairs.get(key));
        }
    }

    private record PreviousReview(ArticleDraftVersionDO version, RecordedReview review) {
    }

    private record RecordedReview(String operationId, VerifiedReview details, Origin origin) {
    }

    private static RecordedReview repairReview(String markdown, ArticleDraftRepairRunDO run) {
        if (run == null || !StringUtils.hasText(run.getOperationId())) {
            return null;
        }
        var result = JsonUtil.parseObject(run.getResultJson(), SavedResult.class);
        if (result == null || !"VERIFIED".equals(result.status()) || !Objects.equals(markdown, result.content()) || markdown == null
                || !run.getOperationId().equals(result.operationId())
                || !Objects.equals(run.getDraftId(), result.draftId())
                || !Objects.equals(run.getBaseVersionNo(), result.baseVersionNo())) {
            return null;
        }
        var review = verifiedReview(markdown, run.getInputJson(), result.review());
        return review == null || review.claims().isEmpty() ? null : new RecordedReview(run.getOperationId(), review, Origin.REPAIR);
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
        return claims.isEmpty() && !review.findings().isEmpty()
                ? null : new VerifiedReview(review.ruleVersion(), review.evidenceFingerprint(), claims);
    }

    private BookChapterEvidence evidence(Chapter chapter, Integer reviewedVersion, RecordedReview review) {
        return new BookChapterEvidence(chapter.chapterId(), chapter.draftId(), chapter.versionNo(), review.operationId(),
                review.details().ruleVersion(), review.details().fingerprint(), review.details().claims(), review.origin(),
                reviewedVersion);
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

    private DraftVersion version(Chapter chapter) {
        return new DraftVersion(chapter.draftId(), chapter.versionNo());
    }

    private DraftVersion version(ArticleDraftVersionDO row) {
        return new DraftVersion(row.getDraftId(), row.getVersionNo());
    }

    private DraftVersion version(ArticleDraftReviewDO row) {
        return new DraftVersion(row.getDraftId(), row.getVersionNo());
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
