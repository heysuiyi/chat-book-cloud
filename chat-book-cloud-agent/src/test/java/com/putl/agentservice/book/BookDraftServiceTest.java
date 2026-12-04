package com.putl.agentservice.book;

import com.putl.agentservice.book.BookWritingPlan.PrerequisiteVersion;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookDraftServiceTest {

    private final FirstDraftService firstDrafts = mock(FirstDraftService.class);
    private final AgentSessionMapper sessions = mock(AgentSessionMapper.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final BookDraftService service = new BookDraftService(new WritingPlanService(sessions), firstDrafts, articles);

    @Test
    void projectsInOrderAndKeepsEarlierChapterResponsibilitiesOutOfEvidence() {
        var book = book(List.of(chapter("basics", List.of()), chapter("methods", List.of("basics")),
                chapter("example", List.of("basics", "methods"))));

        var chapters = service.preview(book).chapters();

        assertEquals(List.of("basics", "methods", "example"),
                chapters.stream().map(BookDraftService.ChapterPlan::chapterId).toList());
        var example = chapters.get(2);
        assertEquals("章节 example", example.plan().goal());
        assertEquals("开发者", example.plan().audience());
        assertEquals(List.of("解释 example"), example.plan().outline());
        assertEquals(List.of("公共资料", "资料 example"), example.plan().materials());
        assertEquals(List.of("basics", "methods"), example.prerequisiteChapterIds());
        assertTrue(example.plan().styleRules().contains("全书目标：解释可复查的基准测试"));
        assertTrue(example.plan().styleRules().contains("前置章节「章节 methods」（methods）计划讲解范围：目标 methods"));
        assertTrue(example.plan().styleRules().contains("保留单位与条件"));
        verifyNoInteractions(sessions, firstDrafts);
    }

    @Test
    void rejectsDuplicateChaptersAndForwardOrDuplicateDependenciesBeforeAnySideEffect() {
        var first = chapter("basics", List.of());
        assertThrows(IllegalArgumentException.class, () -> service.preview(book(List.of(first, first))));
        assertThrows(IllegalArgumentException.class, () -> service.preview(book(List.of(
                chapter("methods", List.of("basics")), first))));
        assertThrows(IllegalArgumentException.class, () -> service.preview(book(List.of(
                first, chapter("methods", List.of("basics", "basics"))))));
        verifyNoInteractions(sessions, firstDrafts);
    }

    @Test
    void requiresOwnedAndConfirmedChapterBeforeDraftGeneration() {
        var request = new BookDraftService.GenerateChapterRequest(book(List.of(chapter("basics", List.of()))),
                "basics", 11, 2);
        when(sessions.selectById(11)).thenReturn(AgentSessionDO.builder().id(11).userId(100).build());
        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            assertThrows(IllegalArgumentException.class, () -> service.generate(request));
            when(sessions.selectById(11)).thenReturn(
                    AgentSessionDO.builder().id(11).userId(7).status(AgentSessionStatus.ACTIVE).build());
            var unconfirmed = assertThrows(IllegalArgumentException.class, () -> service.generate(request));
            assertEquals("请提交已确认的计划版本", unconfirmed.getMessage());
        } finally {
            UserContext.remove();
        }
        verifyNoInteractions(firstDrafts);
    }

    @Test
    void confirmsExactPrerequisiteVersionAndReturnsTheManuscriptReference() {
        var pin = new PrerequisiteVersion("basics", 101, 3);
        var book = pinnedBook(pin);
        var plans = service.preview(book).chapters();
        assertEquals(List.of(pin), plans.get(1).prerequisites());
        assertTrue(plans.get(1).plan().styleRules().contains("前置章节「basics」的约定草稿版本：101@3"));
        assertEquals(List.of("公共资料"), plans.get(1).plan().materials());

        when(sessions.selectById(11)).thenReturn(confirmed(11, 101, plans.get(0).plan()));
        when(sessions.selectById(12)).thenReturn(confirmed(12, null, plans.get(1).plan()));
        var sourceDraft = DraftDetailDTO.builder().draftId(101).userId(7).sourceSessionId(11).currentVersionNo(3).build();
        when(articles.getDraftDetail(101)).thenReturn(CommonResult.success(sourceDraft));
        var request = new BookDraftService.GenerateChapterRequest(book, "methods", 12, 2);
        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            sourceDraft.setCurrentVersionNo(4);
            assertEquals("前置章节已采用其他版本：basics",
                    assertThrows(IllegalArgumentException.class, () -> service.generate(request)).getMessage());
            sourceDraft.setCurrentVersionNo(3);
            sourceDraft.setUserId(9);
            assertEquals("前置章稿不可访问：basics",
                    assertThrows(IllegalArgumentException.class, () -> service.generate(request)).getMessage());
            sourceDraft.setUserId(7);
            when(sessions.selectById(11)).thenReturn(confirmed(11, 101, plans.get(1).plan()));
            assertEquals("前置稿与该章确认计划不匹配：basics",
                    assertThrows(IllegalArgumentException.class, () -> service.generate(request)).getMessage());
            when(sessions.selectById(11)).thenReturn(confirmed(11, 101, plans.get(0).plan()));
            var changedBook = pinnedBook(new PrerequisiteVersion("basics", 101, 4));
            assertEquals("确认版计划与书级计划投影不一致：methods", assertThrows(IllegalArgumentException.class,
                    () -> service.generate(new BookDraftService.GenerateChapterRequest(changedBook, "methods", 12, 2)))
                    .getMessage());
            verifyNoInteractions(firstDrafts);

            when(firstDrafts.generateDraft(any())).thenReturn(
                    DraftGenerateResponse.builder().draftId(102).versionNo(1).planVersion(2).build());
            var receipt = service.generate(request);
            assertEquals(102, receipt.draftId());
            assertEquals(List.of(pin), receipt.prerequisites());
        } finally {
            UserContext.remove();
        }
    }

    @Test
    void rejectsPinsThatDoNotCoverTheDeclaredPrerequisites() {
        assertThrows(IllegalArgumentException.class,
                () -> service.preview(pinnedBook(new PrerequisiteVersion("other", 101, 3))));
        assertThrows(IllegalArgumentException.class,
                () -> service.preview(pinnedBook(new PrerequisiteVersion("basics", 101, 0))));
        verifyNoInteractions(sessions, articles, firstDrafts);
    }

    private static BookWritingPlan pinnedBook(PrerequisiteVersion version) {
        return book(List.of(chapter("basics", List.of()), new BookWritingPlan.Chapter("methods", "方法", "说明方法",
                List.of("方法一"), null, List.of("basics"), List.of(version))));
    }

    private static AgentSessionDO confirmed(int id, Integer draftId, WritingPlan plan) {
        return AgentSessionDO.builder().id(id).userId(7).status(AgentSessionStatus.ACTIVE).targetDraftId(draftId)
                .notebookMode(NotebookMode.WRITING).planVersion(2).writingPlan(JsonUtil.toJsonString(plan)).build();
    }

    private static BookWritingPlan book(List<BookWritingPlan.Chapter> chapters) {
        return new BookWritingPlan("benchmarks", "基准测试", "解释可复查的基准测试", "开发者",
                List.of("公共资料"), List.of("保留单位与条件"), chapters);
    }

    private static BookWritingPlan.Chapter chapter(String id, List<String> prerequisites) {
        return new BookWritingPlan.Chapter(id, "章节 " + id, "目标 " + id, List.of("解释 " + id),
                List.of("资料 " + id), prerequisites);
    }
}
