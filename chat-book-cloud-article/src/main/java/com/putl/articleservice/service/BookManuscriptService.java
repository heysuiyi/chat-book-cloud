package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.putl.articleservice.mapper.ArticleBookEditionMapper;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.entity.ArticleBookEditionDO;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.model.book.BookChapterEvidence;
import com.putl.articleservice.model.book.BookEdition;
import com.putl.articleservice.model.book.BookManuscript;
import com.putl.articleservice.model.book.BookManuscript.Chapter;
import com.putl.articleservice.model.book.BookManuscript.SourceRevision;
import com.putl.articleservice.model.book.BookManuscript.Term;
import com.putl.articleservice.model.book.BookManuscriptCheck;
import com.putl.articleservice.model.book.BookManuscriptCheck.Code;
import com.putl.articleservice.model.book.BookManuscriptCheck.Issue;
import com.putl.articleservice.model.book.BookTerminologyFinding;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class BookManuscriptService {

    private final ArticleDraftMapper drafts;
    private final ArticleBookEditionMapper editions;
    private final BookEvidenceTrace evidenceTrace;

    public BookManuscriptService(ArticleDraftMapper drafts, ArticleBookEditionMapper editions, BookEvidenceTrace evidenceTrace) {
        this.drafts = drafts;
        this.editions = editions;
        this.evidenceTrace = evidenceTrace;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BookManuscriptCheck check(Integer userId, BookManuscript manuscript) {
        return inspect(userId, manuscript).check();
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BookEdition freeze(Integer userId, BookManuscript manuscript) {
        CheckedDrafts snapshot = inspect(userId, manuscript);
        if (!snapshot.check().ready()) {
            throw new IllegalArgumentException("书稿清单存在待处理的章节或依赖，请先检查清单");
        }
        String markdown = render(manuscript, snapshot.drafts());
        var edition = new BookEdition(UUID.randomUUID().toString(), "markdown-v1", sha256(markdown), manuscript,
                snapshot.check().termRevisions(), snapshot.check().terminologyFindings(), snapshot.check().chapterEvidence());
        var stored = new ArticleBookEditionDO();
        stored.setId(edition.editionId());
        stored.setUserId(userId);
        stored.setManifestJson(JsonUtil.toJsonString(edition));
        stored.setMarkdown(markdown);
        if (editions.insert(stored) != 1) {
            throw new IllegalStateException("书稿版本保存失败");
        }
        return edition;
    }

    public BookEdition getEdition(Integer userId, String editionId) {
        var stored = requireEdition(userId, editionId, ArticleBookEditionDO::getManifestJson);
        BookEdition edition = JsonUtil.parseObject(stored.getManifestJson(), BookEdition.class);
        if (edition == null) {
            throw new IllegalStateException("已保存的书稿清单无法读取");
        }
        return edition;
    }

    public byte[] download(Integer userId, String editionId) {
        return requireEdition(userId, editionId, ArticleBookEditionDO::getMarkdown).getMarkdown().getBytes(StandardCharsets.UTF_8);
    }

    private CheckedDrafts inspect(Integer userId, BookManuscript manuscript) {
        if (userId == null || manuscript == null || !StringUtils.hasText(manuscript.bookId())
                || !StringUtils.hasText(manuscript.title()) || manuscript.chapters().isEmpty()) {
            throw new IllegalArgumentException("书稿须提供作者、书稿 ID、标题和章节");
        }
        Map<String, String> termRevisions = new LinkedHashMap<>();
        for (Term term : manuscript.glossary()) {
            if (!StringUtils.hasText(term.termId()) || !StringUtils.hasText(term.name())
                    || !StringUtils.hasText(term.definition()) || termRevisions.containsKey(term.termId())) {
                throw new IllegalArgumentException("共享术语须提供唯一 ID、名称和定义");
            }
            termRevisions.put(term.termId(), sha256(JsonUtil.toJsonString(term)));
        }
        var terminology = new BookTerminologyCheck(manuscript.glossary());
        Map<String, String> sourceVersions = new HashMap<>();
        for (SourceRevision source : manuscript.sources()) {
            if (!StringUtils.hasText(source.sourceId()) || !StringUtils.hasText(source.version())
                    || sourceVersions.putIfAbsent(source.sourceId(), source.version()) != null) {
                throw new IllegalArgumentException("共享来源须提供唯一 ID 和版本");
            }
        }
        Map<String, Chapter> byChapterId = new LinkedHashMap<>();
        Map<String, Integer> order = new HashMap<>();
        for (Chapter chapter : manuscript.chapters()) {
            if (!StringUtils.hasText(chapter.chapterId()) || !StringUtils.hasText(chapter.title())
                    || !positive(chapter.draftId()) || !positive(chapter.versionNo())
                    || byChapterId.putIfAbsent(chapter.chapterId(), chapter) != null) {
                throw new IllegalArgumentException("章节须提供唯一 ID、标题、草稿 ID 和版本");
            }
            order.put(chapter.chapterId(), order.size());
        }

        // 通过一次读取取得同一数据库快照中的正文和已采用版本。
        List<Integer> draftIds = manuscript.chapters().stream().map(Chapter::draftId).distinct().toList();
        Map<Integer, ArticleDraftDO> ownedDrafts = drafts.selectList(Wrappers.<ArticleDraftDO>lambdaQuery()
                        .eq(ArticleDraftDO::getUserId, userId).in(ArticleDraftDO::getId, draftIds))
                .stream().collect(Collectors.toMap(ArticleDraftDO::getId, Function.identity()));
        List<Issue> issues = new ArrayList<>();
        List<BookTerminologyFinding> findings = new ArrayList<>();
        List<Chapter> adopted = new ArrayList<>();
        Set<String> needsRecheck = new HashSet<>();
        for (Chapter chapter : manuscript.chapters()) {
            ArticleDraftDO draft = ownedDrafts.get(chapter.draftId());
            if (checkDraft(chapter, draft, issues)) {
                findings.addAll(terminology.find(chapter, draft.getContent()));
                adopted.add(chapter);
            }
            checkTerms(chapter, termRevisions, issues);
            checkPrerequisites(chapter, byChapterId, order, ownedDrafts, needsRecheck, issues);
        }
        List<BookChapterEvidence> chapterEvidence = evidenceTrace.capture(adopted, ownedDrafts, issues);
        for (BookChapterEvidence trace : chapterEvidence) {
            checkSources(trace, sourceVersions, issues);
        }
        var factConflicts = BookFactCheck.find(adopted, ownedDrafts, issues);
        issues.sort(Comparator.comparingInt(issue -> order.get(issue.chapterId())));
        return new CheckedDrafts(new BookManuscriptCheck(issues.isEmpty() && factConflicts.isEmpty(),
                termRevisions, List.copyOf(issues), List.copyOf(findings), chapterEvidence, factConflicts), ownedDrafts);
    }

    private void checkSources(BookChapterEvidence trace, Map<String, String> sourceVersions, List<Issue> issues) {
        trace.claims().stream().flatMap(claim -> claim.evidence().stream())
                .map(quote -> new SourceRevision(quote.sourceId(), quote.version())).distinct()
                .forEach(source -> {
                    String current = sourceVersions.get(source.sourceId());
                    if (current != null && !current.equals(source.version())) {
                        issues.add(new Issue(Code.SOURCE_CHANGED, trace.chapterId(), source.sourceId(), source.version(), current));
                    }
                });
    }

    private boolean checkDraft(Chapter chapter, ArticleDraftDO draft, List<Issue> issues) {
        String draftId = chapter.draftId().toString();
        String expected = chapter.versionNo().toString();
        if (draft == null) {
            issues.add(new Issue(Code.DRAFT_UNAVAILABLE, chapter.chapterId(), draftId, expected, null));
        } else if (!Objects.equals(chapter.versionNo(), draft.getCurrentVersionNo())) {
            issues.add(new Issue(Code.DRAFT_VERSION_CHANGED, chapter.chapterId(), draftId, expected,
                    Objects.toString(draft.getCurrentVersionNo(), null)));
        } else if (!StringUtils.hasText(draft.getContent())) {
            issues.add(new Issue(Code.DRAFT_EMPTY, chapter.chapterId(), draftId, expected, expected));
        } else {
            return true;
        }
        return false;
    }

    private void checkTerms(Chapter chapter, Map<String, String> termRevisions, List<Issue> issues) {
        for (var term : chapter.terms()) {
            String actual = termRevisions.get(term.termId());
            if (actual == null || !actual.equals(term.revision())) {
                issues.add(new Issue(actual == null ? Code.TERM_MISSING : Code.TERM_CHANGED,
                        chapter.chapterId(), term.termId(), term.revision(), actual));
            }
        }
    }

    private void checkPrerequisites(Chapter chapter, Map<String, Chapter> byId, Map<String, Integer> order,
                                    Map<Integer, ArticleDraftDO> ownedDrafts, Set<String> needsRecheck,
                                    List<Issue> issues) {
        for (var dependency : chapter.prerequisites()) {
            Chapter prerequisite = byId.get(dependency.chapterId());
            String expected = chapterRevision(dependency.draftId(), dependency.versionNo());
            if (prerequisite == null) {
                issues.add(new Issue(Code.CHAPTER_MISSING, chapter.chapterId(), dependency.chapterId(), expected, null));
                continue;
            }
            String actual = chapterRevision(prerequisite.draftId(), prerequisite.versionNo());
            if (order.get(prerequisite.chapterId()) >= order.get(chapter.chapterId())) {
                issues.add(new Issue(Code.CHAPTER_ORDER, chapter.chapterId(), dependency.chapterId(), expected, actual));
                continue;
            }
            ArticleDraftDO adopted = ownedDrafts.get(prerequisite.draftId());
            if (actual.equals(expected) && adopted != null && positive(adopted.getCurrentVersionNo())) {
                actual = chapterRevision(prerequisite.draftId(), adopted.getCurrentVersionNo());
            }
            if (!actual.equals(expected)) {
                issues.add(new Issue(Code.CHAPTER_CHANGED, chapter.chapterId(), dependency.chapterId(), expected, actual));
                needsRecheck.add(chapter.chapterId());
            } else if (needsRecheck.contains(prerequisite.chapterId())) {
                issues.add(new Issue(Code.CHAPTER_RECHECK_REQUIRED, chapter.chapterId(), dependency.chapterId(), null, null));
                needsRecheck.add(chapter.chapterId());
            }
        }
    }

    private String render(BookManuscript manuscript, Map<Integer, ArticleDraftDO> ownedDrafts) {
        var text = new StringBuilder().append("# ").append(manuscript.title()).append("\n\n");
        for (Chapter chapter : manuscript.chapters()) {
            text.append("## ").append(chapter.title()).append("\n\n")
                    .append(ownedDrafts.get(chapter.draftId()).getContent()).append("\n\n");
        }
        if (!manuscript.glossary().isEmpty()) {
            text.append("## 术语\n\n");
            for (Term term : manuscript.glossary()) {
                text.append("### ").append(term.name()).append("\n\n").append(term.definition()).append("\n\n");
            }
        }
        return text.toString();
    }

    private ArticleBookEditionDO requireEdition(Integer userId, String editionId,
                                                SFunction<ArticleBookEditionDO, String> payload) {
        if (userId == null || !StringUtils.hasText(editionId)) {
            throw new IllegalArgumentException("缺少作者或书稿版本 ID");
        }
        var edition = editions.selectOne(Wrappers.<ArticleBookEditionDO>lambdaQuery()
                .select(payload)
                .eq(ArticleBookEditionDO::getId, editionId).eq(ArticleBookEditionDO::getUserId, userId));
        if (edition == null) {
            throw new IllegalArgumentException("书稿版本不存在或无权访问");
        }
        return edition;
    }

    private boolean positive(Integer value) {
        return value != null && value > 0;
    }

    private String chapterRevision(Integer draftId, Integer versionNo) {
        return draftId + "@" + versionNo;
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("无法计算书稿内容指纹", ex);
        }
    }

    private record CheckedDrafts(BookManuscriptCheck check, Map<Integer, ArticleDraftDO> drafts) {
    }
}
