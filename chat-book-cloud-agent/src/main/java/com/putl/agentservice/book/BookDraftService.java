package com.putl.agentservice.book;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.putl.agentservice.book.BookWritingPlan.PrerequisiteVersion;
import com.putl.agentservice.draft.DraftEvidenceReview;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest.Evidence;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class BookDraftService {

    private static final int MAX_EXCERPT_LENGTH = 24_000;

    private final WritingPlanService writingPlans;
    private final PlanDocumentService planDocuments;
    private final FirstDraftService firstDrafts;
    private final ArticleClient articles;
    private final DraftEvidenceReview evidenceReview;

    public BookDraftService(WritingPlanService writingPlans, FirstDraftService firstDrafts, ArticleClient articles,
                            DraftEvidenceReview evidenceReview, PlanDocumentService planDocuments) {
        this.writingPlans = writingPlans;
        this.planDocuments = planDocuments;
        this.firstDrafts = firstDrafts;
        this.articles = articles;
        this.evidenceReview = evidenceReview;
    }

    public Preview preview(BookWritingPlan book) {
        if (book == null || book.chapters() == null || book.chapters().isEmpty()) {
            throw new IllegalArgumentException("书级计划至少需要一章");
        }
        String bookId = required(book.bookId(), "书稿 ID");
        String title = required(book.title(), "书名");
        String goal = required(book.goal(), "全书目标");
        String audience = required(book.audience(), "全书读者");
        Map<String, ChapterPlan> chapters = new LinkedHashMap<>();
        for (BookWritingPlan.Chapter chapter : book.chapters()) {
            if (chapter == null) {
                throw new IllegalArgumentException("书级计划不能包含空章节");
            }
            String chapterId = required(chapter.chapterId(), "章节 ID");
            String chapterTitle = required(chapter.title(), "章节标题");
            String chapterGoal = required(chapter.goal(), "章节目标");
            if (chapters.containsKey(chapterId)) {
                throw new IllegalArgumentException("重复章节 ID：" + chapterId);
            }
            if (chapterTitle.lines().count() != 1 || chapterTitle.length() > 255) {
                throw new IllegalArgumentException("章节标题必须为 255 字符以内的单行文本：" + chapterId);
            }
            List<String> prerequisites = prerequisites(chapter.prerequisites(), chapters, chapterId);
            List<PrerequisiteVersion> versions = versions(chapter.prerequisiteVersions(), prerequisites);

            List<String> rules = new ArrayList<>();
            rules.add("书稿：" + title + "（" + bookId + "）");
            rules.add("全书目标：" + goal);
            rules.add("本章（" + chapterId + "）职责：" + chapterGoal);
            for (String prerequisite : prerequisites) {
                ChapterPlan earlier = chapters.get(prerequisite);
                rules.add("前置章节「" + earlier.title() + "」（" + earlier.chapterId() + "）计划讲解范围：" + earlier.goal());
            }
            for (PrerequisiteVersion version : versions) {
                rules.add("前置章节「" + version.chapterId() + "」的约定草稿版本："
                        + version.draftId() + "@" + version.versionNo());
            }
            append(rules, book.styleRules());

            List<String> materials = new ArrayList<>();
            append(materials, book.materials());
            append(materials, chapter.materials());
            WritingPlan plan = new WritingPlan(chapterTitle, audience, chapter.outline(), materials, rules, List.of());
            if (plan.outline().isEmpty()) {
                throw new IllegalArgumentException("章节需要至少一节提纲：" + chapterId);
            }
            chapters.put(chapterId, new ChapterPlan(chapterId, chapterTitle, chapterGoal, prerequisites, versions, plan));
        }
        return new Preview(bookId, title, List.copyOf(chapters.values()));
    }

    public ChapterDraft generate(GenerateChapterRequest request) {
        Preview preview = preview(request.book());
        String chapterId = required(request.chapterId(), "章节 ID");
        ChapterPlan chapter = chapter(preview, chapterId);
        String userId = UserContext.getUserId();
        AgentSessionDO session = requireChapterPlan(chapter, request.sessionId(), request.planVersion(), userId);
        for (PrerequisiteVersion version : chapter.prerequisites()) {
            verifyPrerequisite(version, chapter(preview, version.chapterId()), userId);
        }
        GenerateDraftRequest draftRequest = new GenerateDraftRequest();
        draftRequest.setSessionId(request.sessionId());
        draftRequest.setPlanVersion(request.planVersion());
        draftRequest.setGenerationMode(GenerateDraftRequest.GenerationMode.SECTIONAL);
        DraftGenerateResponse draft = hasChapterDocument(session.getId(), request.planVersion(), userId)
                ? firstDrafts.generateChapterDraft(draftRequest, chapter.plan())
                : firstDrafts.generateDraft(draftRequest);
        return new ChapterDraft(preview.bookId(), chapterId, chapter.title(), request.sessionId(),
                draft.getPlanVersion(), draft.getDraftId(), draft.getVersionNo(), chapter.prerequisiteChapterIds(),
                chapter.prerequisites());
    }

    public ChapterReview recheck(RecheckChapterRequest request) {
        Preview preview = preview(request.book());
        ChapterPlan target = chapter(preview, required(request.chapterId(), "章节 ID"));
        String userId = UserContext.getUserId();
        AgentSessionDO session = requireChapterPlan(target, request.sessionId(), request.planVersion(), userId);
        DraftDetailDTO draft = requireReviewTarget(target, session, request.draftId(), request.baseVersionNo(), userId);

        List<PrerequisiteExcerpt> excerpts = validatedExcerpts(target, request.excerpts());
        List<Evidence> evidence = new ArrayList<>();
        for (PrerequisiteExcerpt excerpt : excerpts) {
            ChapterPlan source = chapter(preview, excerpt.chapterId());
            DraftDetailDTO prerequisite = verifyPrerequisite(excerpt.reference(), source, userId);
            String content = prerequisite.getContent();
            if (content == null || excerpt.endOffset() > content.length()
                    || splitsSurrogatePair(content, excerpt.startOffset()) || splitsSurrogatePair(content, excerpt.endOffset())) {
                throw new IllegalArgumentException("前置章稿摘录区间超出正文或切断字符：" + source.chapterId());
            }
            String passage = content.substring(excerpt.startOffset(), excerpt.endOffset());
            if (!StringUtils.hasText(passage)) {
                throw new IllegalArgumentException("前置章稿摘录为空：" + source.chapterId());
            }
            evidence.add(new Evidence("chapter:" + source.chapterId(), excerpt.versionNo().toString(),
                    "draft:" + excerpt.draftId() + "#utf16=" + excerpt.startOffset() + "-" + excerpt.endOffset(), passage));
        }

        DraftReviewReport report = evidenceReview.reviewChapterDependencies(draft, evidence);
        session = requireChapterPlan(target, request.sessionId(), request.planVersion(), userId);
        requireReviewTarget(target, session, request.draftId(), request.baseVersionNo(), userId);
        for (PrerequisiteExcerpt excerpt : excerpts) {
            verifyPrerequisite(excerpt.reference(), chapter(preview, excerpt.chapterId()), userId);
        }
        return new ChapterReview(preview.bookId(), target.chapterId(), List.copyOf(evidence), report);
    }

    public ChapterSource reviewSource(RecheckSourceRequest request) {
        Preview preview = preview(request.book());
        ChapterPlan target = chapter(preview, required(request.chapterId(), "章节 ID"));
        String userId = UserContext.getUserId();
        var session = requireChapterPlan(target, request.sessionId(), request.planVersion(), userId);
        requireReviewTarget(target, session, request.draftId(), request.baseVersionNo(), userId);
        var source = request.source();
        if (source == null || !target.prerequisiteChapterIds().contains(source.chapterId())) {
            throw new IllegalArgumentException("请选择直接前置章稿的摘录");
        }
        validateSourceReference(target, source);
        var draft = verifyPrerequisite(source, chapter(preview, source.chapterId()), userId);
        if (!StringUtils.hasText(draft.getContent())) {
            throw new IllegalArgumentException("前置章稿正文为空：" + source.chapterId());
        }
        return new ChapterSource(source.chapterId(), source.draftId(), source.versionNo(), draft.getContent());
    }

    private AgentSessionDO requireChapterPlan(ChapterPlan chapter, Integer sessionId, Integer planVersion, String userId) {
        if (!positive(sessionId) || !positive(planVersion)) {
            throw new IllegalArgumentException("请提交本章的会话 ID 和计划文档版本");
        }
        AgentSessionDO session = writingPlans.requireOwnedSession(sessionId, userId);
        var document = planDocuments.findVersion(sessionId, userId, planVersion);
        if (document != null) {
            if (!chapter.markdown().equals(document.markdown())) {
                throw new IllegalArgumentException("计划文档与书级计划投影不一致：" + chapter.chapterId());
            }
            return session;
        }
        // 已有书稿仍需校验保存时的来源。新章节通过 Markdown 工具保存预览提供的文档。
        if (!chapter.plan().equals(writingPlans.requireConfirmedPlan(session, planVersion))) {
            throw new IllegalArgumentException("确认版计划与书级计划投影不一致：" + chapter.chapterId());
        }
        return session;
    }

    private boolean hasChapterDocument(Integer sessionId, Integer planVersion, String userId) {
        return planDocuments.findVersion(sessionId, userId, planVersion) != null;
    }

    private DraftDetailDTO requireReviewTarget(ChapterPlan chapter, AgentSessionDO session, Integer draftId,
                                              Integer baseVersionNo, String userId) {
        if (!positive(draftId) || !positive(baseVersionNo) || !draftId.equals(session.getTargetDraftId())) {
            throw new IllegalArgumentException("请提供本章会话关联的草稿及采用版本");
        }
        DraftDetailDTO draft = requireOwnedDraft(draftId, userId, "待复验章稿不可访问：" + chapter.chapterId());
        if (!baseVersionNo.equals(draft.getCurrentVersionNo())) {
            throw new IllegalArgumentException("待复验章稿已采用其他版本：" + chapter.chapterId());
        }
        return draft;
    }

    private static List<PrerequisiteExcerpt> validatedExcerpts(ChapterPlan chapter, List<PrerequisiteExcerpt> excerpts) {
        if (excerpts == null || excerpts.isEmpty()) {
            throw new IllegalArgumentException("请选择直接前置章稿的摘录");
        }
        int length = 0;
        Set<String> selected = new HashSet<>();
        for (PrerequisiteExcerpt excerpt : excerpts) {
            if (excerpt == null || !StringUtils.hasText(excerpt.chapterId())
                    || !chapter.prerequisiteChapterIds().contains(excerpt.chapterId())
                    || !selected.add(excerpt.chapterId())) {
                throw new IllegalArgumentException("摘录须来自不同的直接前置章");
            }
            validateSourceReference(chapter, excerpt.reference());
            if (excerpt.startOffset() == null || excerpt.endOffset() == null
                    || excerpt.startOffset() < 0 || excerpt.endOffset() <= excerpt.startOffset()
                    || excerpt.endOffset() - excerpt.startOffset() > MAX_EXCERPT_LENGTH - length) {
                throw new IllegalArgumentException("前置章稿摘录区间无效或超出总长度上限");
            }
            length += excerpt.endOffset() - excerpt.startOffset();
        }
        return List.copyOf(excerpts);
    }

    private static void validateSourceReference(ChapterPlan chapter, PrerequisiteVersion source) {
        if (!positive(source.draftId()) || !positive(source.versionNo())
                || chapter.prerequisites().stream().anyMatch(pin -> pin.chapterId().equals(source.chapterId())
                    && !pin.draftId().equals(source.draftId()))) {
            throw new IllegalArgumentException("摘录须来自指定前置章稿的采用版本：" + source.chapterId());
        }
    }

    private static boolean splitsSurrogatePair(String content, int offset) {
        return offset > 0 && offset < content.length()
                && Character.isSurrogatePair(content.charAt(offset - 1), content.charAt(offset));
    }

    private static boolean positive(Integer value) {
        return value != null && value > 0;
    }

    private static ChapterPlan chapter(Preview preview, String chapterId) {
        return preview.chapters().stream().filter(item -> item.chapterId().equals(chapterId))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("书级计划中没有对应章节：" + chapterId));
    }

    private DraftDetailDTO verifyPrerequisite(PrerequisiteVersion version, ChapterPlan chapter, String userId) {
        DraftDetailDTO draft = requireOwnedDraft(version.draftId(), userId, "前置章稿不可访问：" + chapter.chapterId());
        var session = writingPlans.requireOwnedSession(draft.getSourceSessionId(), userId);
        var document = positive(draft.getSourcePlanVersion())
                ? planDocuments.findVersion(session.getId(), userId, draft.getSourcePlanVersion()) : null;
        var notebook = writingPlans.snapshot(session);
        boolean matchingPlan = document == null ? notebook.mode() == NotebookMode.WRITING && chapter.plan().equals(notebook.plan())
                : chapter.markdown().equals(document.markdown());
        if (!version.draftId().equals(session.getTargetDraftId()) || !matchingPlan) {
            throw new IllegalArgumentException("前置稿与该章确认计划不匹配：" + chapter.chapterId());
        }
        if (!version.versionNo().equals(draft.getCurrentVersionNo())) {
            throw new IllegalArgumentException("前置章节已采用其他版本：" + chapter.chapterId());
        }
        return draft;
    }

    private DraftDetailDTO requireOwnedDraft(Integer draftId, String userId, String error) {
        var response = articles.getDraftDetail(draftId);
        var draft = response == null || !response.isSuccess() ? null : response.getData();
        if (draft == null || !draftId.equals(draft.getDraftId())
                || !userId.equals(Objects.toString(draft.getUserId(), null))) {
            throw new IllegalArgumentException(error);
        }
        return draft;
    }

    private static List<PrerequisiteVersion> versions(List<PrerequisiteVersion> values, List<String> prerequisites) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        Map<String, PrerequisiteVersion> byChapter = new LinkedHashMap<>();
        for (PrerequisiteVersion version : values) {
            if (version == null || version.draftId() == null || version.draftId() <= 0
                    || version.versionNo() == null || version.versionNo() <= 0) {
                throw new IllegalArgumentException("前置章节须提供有效的草稿 ID 和版本");
            }
            String id = required(version.chapterId(), "前置章节 ID");
            if (byChapter.putIfAbsent(id, new PrerequisiteVersion(id, version.draftId(), version.versionNo())) != null) {
                throw new IllegalArgumentException("前置章节版本重复：" + id);
            }
        }
        if (byChapter.size() != prerequisites.size() || !byChapter.keySet().containsAll(prerequisites)) {
            throw new IllegalArgumentException("前置版本列表须与前置章节完整对应");
        }
        return prerequisites.stream().map(byChapter::get).toList();
    }

    private static List<String> prerequisites(List<String> values, Map<String, ChapterPlan> chapters, String chapterId) {
        if (values == null) {
            return List.of();
        }
        List<String> ids = values.stream().map(value -> required(value, "前置章节 ID")).toList();
        if (ids.stream().distinct().count() != ids.size()) {
            throw new IllegalArgumentException("重复前置章节：" + chapterId);
        }
        for (String id : ids) {
            if (!chapters.containsKey(id)) {
                throw new IllegalArgumentException("前置章节必须在引用章之前：" + chapterId + " → " + id);
            }
        }
        return ids;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺少" + field);
        }
        return value.strip();
    }

    private static void append(List<String> target, List<String> values) {
        if (values != null) {
            target.addAll(values);
        }
    }

    public record Preview(String bookId, String title, List<ChapterPlan> chapters) {
    }

    public record ChapterPlan(String chapterId, String title, String goal, List<String> prerequisiteChapterIds,
                              @JsonInclude(JsonInclude.Include.NON_EMPTY) List<PrerequisiteVersion> prerequisites,
                              WritingPlan plan) {
        @JsonProperty("markdown")
        public String markdown() {
            return PlanDocumentService.render(plan);
        }
    }

    public record GenerateChapterRequest(BookWritingPlan book, String chapterId, Integer sessionId, Integer planVersion) {
    }

    public record RecheckChapterRequest(BookWritingPlan book, String chapterId, Integer sessionId, Integer planVersion,
                                        Integer draftId, Integer baseVersionNo, List<PrerequisiteExcerpt> excerpts) {
    }

    public record RecheckSourceRequest(BookWritingPlan book, String chapterId, Integer sessionId, Integer planVersion,
                                       Integer draftId, Integer baseVersionNo, PrerequisiteVersion source) {
    }

    public record ChapterSource(String chapterId, Integer draftId, Integer versionNo, String content) {
    }

    public record PrerequisiteExcerpt(String chapterId, Integer draftId, Integer versionNo,
                                      Integer startOffset, Integer endOffset) {
        PrerequisiteVersion reference() {
            return new PrerequisiteVersion(chapterId, draftId, versionNo);
        }
    }

    public record ChapterReview(String bookId, String chapterId, List<Evidence> evidence, DraftReviewReport report) {
    }

    public record ChapterDraft(String bookId, String chapterId, String title, Integer sessionId, Integer planVersion,
                               Integer draftId, Integer versionNo, List<String> prerequisiteChapterIds,
                               @JsonInclude(JsonInclude.Include.NON_EMPTY) List<PrerequisiteVersion> prerequisites) {
    }
}
