package com.putl.agentservice.book;

import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.notebook.WritingPlanService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookDraftServiceTest {

    private final FirstDraftService firstDrafts = mock(FirstDraftService.class);
    private final AgentSessionMapper sessions = mock(AgentSessionMapper.class);
    private final BookDraftService service = new BookDraftService(new WritingPlanService(sessions), firstDrafts);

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

    private static BookWritingPlan book(List<BookWritingPlan.Chapter> chapters) {
        return new BookWritingPlan("benchmarks", "基准测试", "解释可复查的基准测试", "开发者",
                List.of("公共资料"), List.of("保留单位与条件"), chapters);
    }

    private static BookWritingPlan.Chapter chapter(String id, List<String> prerequisites) {
        return new BookWritingPlan.Chapter(id, "章节 " + id, "目标 " + id, List.of("解释 " + id),
                List.of("资料 " + id), prerequisites);
    }
}
