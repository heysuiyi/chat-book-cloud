package com.putl.agentservice.book;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.putl.agentservice.book.BookWritingPlan.PrerequisiteVersion;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.articleservice.api.ArticleClient;
import fun.amireux.chat.book.framework.common.context.UserContext;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class BookDraftService {

    private final WritingPlanService writingPlans;
    private final FirstDraftService firstDrafts;

    private final ArticleClient articles;

    public BookDraftService(WritingPlanService writingPlans, FirstDraftService firstDrafts, ArticleClient articles) {
        this.writingPlans = writingPlans;
        this.firstDrafts = firstDrafts;
        this.articles = articles;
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
        if (request.sessionId() == null || request.sessionId() <= 0
                || request.planVersion() == null || request.planVersion() <= 0) {
            throw new IllegalArgumentException("请提交本章的会话 ID 和确认版计划");
        }
        String userId = UserContext.getUserId();
        var session = writingPlans.requireOwnedSession(request.sessionId(), userId);
        WritingPlan confirmed = writingPlans.requireConfirmedPlan(session, request.planVersion());
        if (!chapter.plan().equals(confirmed)) {
            throw new IllegalArgumentException("确认版计划与书级计划投影不一致：" + chapterId);
        }
        for (PrerequisiteVersion version : chapter.prerequisites()) {
            verifyPrerequisite(version, chapter(preview, version.chapterId()), userId);
        }
        GenerateDraftRequest draftRequest = new GenerateDraftRequest();
        draftRequest.setSessionId(request.sessionId());
        draftRequest.setPlanVersion(request.planVersion());
        draftRequest.setGenerationMode(GenerateDraftRequest.GenerationMode.SECTIONAL);
        DraftGenerateResponse draft = firstDrafts.generateDraft(draftRequest);
        return new ChapterDraft(preview.bookId(), chapterId, chapter.title(), request.sessionId(),
                draft.getPlanVersion(), draft.getDraftId(), draft.getVersionNo(), chapter.prerequisiteChapterIds(),
                chapter.prerequisites());
    }

    private static ChapterPlan chapter(Preview preview, String chapterId) {
        return preview.chapters().stream().filter(item -> item.chapterId().equals(chapterId))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("书级计划中没有对应章节：" + chapterId));
    }

    private void verifyPrerequisite(PrerequisiteVersion version, ChapterPlan chapter, String userId) {
        var response = articles.getDraftDetail(version.draftId());
        var draft = response == null || !response.isSuccess() ? null : response.getData();
        if (draft == null || !Objects.equals(draft.getDraftId(), version.draftId())
                || !userId.equals(Objects.toString(draft.getUserId(), null))) {
            throw new IllegalArgumentException("前置章稿不可访问：" + chapter.chapterId());
        }
        var session = writingPlans.requireOwnedSession(draft.getSourceSessionId(), userId);
        var notebook = writingPlans.snapshot(session);
        if (!version.draftId().equals(session.getTargetDraftId()) || notebook.mode() != NotebookMode.WRITING
                || !chapter.plan().equals(notebook.plan())) {
            throw new IllegalArgumentException("前置稿与该章确认计划不匹配：" + chapter.chapterId());
        }
        if (!version.versionNo().equals(draft.getCurrentVersionNo())) {
            throw new IllegalArgumentException("前置章节已采用其他版本：" + chapter.chapterId());
        }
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
    }

    public record GenerateChapterRequest(BookWritingPlan book, String chapterId, Integer sessionId, Integer planVersion) {
    }

    public record ChapterDraft(String bookId, String chapterId, String title, Integer sessionId, Integer planVersion,
                               Integer draftId, Integer versionNo, List<String> prerequisiteChapterIds,
                               @JsonInclude(JsonInclude.Include.NON_EMPTY) List<PrerequisiteVersion> prerequisites) {
    }
}
