package com.putl.agentservice.book;

import com.putl.agentservice.book.BookDraftService.PrerequisiteExcerpt;
import com.putl.agentservice.book.BookDraftService.RecheckChapterRequest;
import com.putl.agentservice.book.BookDraftService.RecheckSourceRequest;
import com.putl.agentservice.book.BookWritingPlan.PrerequisiteVersion;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Assessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.ClaimAssessment;
import com.putl.agentservice.client.task.DraftEvidenceReviewTask.Quote;
import com.putl.agentservice.draft.DraftEvidenceReview;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.model.vo.DraftReviewReport.SupportStatus;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookDraftServiceTest {

    private final FirstDraftService firstDrafts = mock(FirstDraftService.class);
    private final AgentSessionMapper sessions = mock(AgentSessionMapper.class);
    private final ArticleClient articles = mock(ArticleClient.class);
    private final ModelTaskExecutor reviewEngine = mock(ModelTaskExecutor.class);
    private final DraftEvidenceReviewTask reviewTask = mock(DraftEvidenceReviewTask.class);
    private final PlanDocumentService documents = mock(PlanDocumentService.class);
    private final BookDraftService service = new BookDraftService(new WritingPlanService(sessions), firstDrafts, articles,
            new DraftEvidenceReview(reviewEngine, reviewTask), documents);

    @Test
    void generatesAChapterFromTheSavedMarkdownWithoutConfirmingALegacyPlan() {
        var book = book(List.of(chapter("basics", List.of())));
        var chapter = service.preview(book).chapters().get(0);
        when(sessions.selectById(11)).thenReturn(AgentSessionDO.builder().id(11).userId(7).build());
        when(documents.findVersion(11, "7", 1)).thenReturn(new PlanDocumentService.Document(1, chapter.markdown()));
        when(firstDrafts.generateChapterDraft(any(), eq(chapter.plan()))).thenReturn(
                DraftGenerateResponse.builder().draftId(102).versionNo(1).planVersion(1).build());
        UserContext.setUser(UserInfo.builder().userId("7").build());

        var receipt = service.generate(new BookDraftService.GenerateChapterRequest(book, "basics", 11, 1));

        assertEquals(102, receipt.draftId());
    }

    @AfterEach
    void clearAuthor() {
        UserContext.remove();
    }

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

    @Test
    void reviewsTheDownstreamClaimAgainstARealExcerptFromTheNewPrerequisiteVersion() {
        var scenario = dependencyScenario();
        when(reviewEngine.execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any())).thenAnswer(call -> {
            ModelTaskContext context = call.getArgument(1);
            assertTrue(context.isChapterDependencyReview());
            assertEquals("本例沿用旧定义，活跃用户按登录统计。", context.getCurrentContent());
            var evidence = context.getReviewEvidence().get(0);
            assertEquals("chapter:basics", evidence.sourceId());
            assertEquals("4", evidence.version());
            assertEquals("draft:101#utf16=3-16", evidence.locator());
            assertEquals("活跃用户以完成任务为准。\n", evidence.excerpt());
            return new AiInvocationResult<>(conflict("活跃用户以完成任务为准。"), 1, 2, 3, "test");
        });

        var report = service.recheck(scenario.request());

        assertEquals("methods", report.chapterId());
        assertEquals(1, report.report().baseVersionNo());
        assertEquals("chapter-dependency-evidence-v1", report.report().ruleVersion());
        assertEquals(64, report.report().evidenceFingerprint().length());
        var finding = report.report().findings().get(0);
        assertEquals(scenario.target().getContent().indexOf(finding.claim()), finding.startOffset());
        assertEquals(SupportStatus.INSUFFICIENT, finding.status());
        assertEquals("活跃用户以完成任务为准。", finding.evidence().get(0).quote());
        assertEquals("4", finding.evidence().get(0).version());
        verifyNoInteractions(firstDrafts);
    }

    @Test
    void sourceSelectionReadsOnlyTheAuthorizedAdoptedDirectPrerequisite() {
        var scenario = dependencyScenario();
        var target = scenario.request();
        var selection = new RecheckSourceRequest(target.book(), target.chapterId(), target.sessionId(), target.planVersion(),
                target.draftId(), target.baseVersionNo(), new PrerequisiteVersion("basics", 101, 4));

        var source = service.reviewSource(selection);

        assertEquals("basics", source.chapterId());
        assertEquals(101, source.draftId());
        assertEquals(4, source.versionNo());
        assertEquals(scenario.source().getContent(), source.content());
        for (var invalid : List.of(new PrerequisiteVersion("unrelated", 101, 4),
                new PrerequisiteVersion("basics", 105, 4), new PrerequisiteVersion("basics", 101, 3))) {
            assertThrows(IllegalArgumentException.class, () -> service.reviewSource(new RecheckSourceRequest(
                    target.book(), target.chapterId(), target.sessionId(), target.planVersion(),
                    target.draftId(), target.baseVersionNo(), invalid)));
        }
        scenario.source().setUserId(8);
        assertThrows(IllegalArgumentException.class, () -> service.reviewSource(selection));
        verifyNoInteractions(reviewEngine, firstDrafts);
    }

    @Test
    void rejectsOtherChaptersOldVersionsAndInvalidRangesBeforeModelCall() {
        var scenario = dependencyScenario();
        for (var excerpt : List.of(new PrerequisiteExcerpt(null, 101, 4, 3, 16),
                new PrerequisiteExcerpt("unrelated", 101, 4, 3, 16),
                new PrerequisiteExcerpt("basics", 105, 4, 3, 16),
                new PrerequisiteExcerpt("basics", 101, 3, 3, 16),
                new PrerequisiteExcerpt("basics", 101, 4, 3, 999),
                new PrerequisiteExcerpt("basics", 101, 4, 1, 3))) {
            var valid = scenario.request();
            var request = new RecheckChapterRequest(valid.book(), valid.chapterId(), valid.sessionId(), valid.planVersion(),
                    valid.draftId(), valid.baseVersionNo(), List.of(excerpt));
            assertThrows(IllegalArgumentException.class, () -> service.recheck(request));
        }
        verifyNoInteractions(reviewEngine, firstDrafts);
    }

    @Test
    void rejectsFabricatedQuotesAndReportsThatRaceWithAdoption() {
        var scenario = dependencyScenario();
        when(reviewEngine.execute(eq(reviewTask), any(ModelTaskContext.class), isNull(), any()))
                .thenReturn(new AiInvocationResult<>(conflict("活跃用户以阅读为准。"), 1, 2, 3, "test"))
                .thenAnswer(call -> {
                    scenario.source().setCurrentVersionNo(5);
                    return new AiInvocationResult<>(conflict("活跃用户以完成任务为准。"), 1, 2, 3, "test");
                }).thenAnswer(call -> {
                    scenario.target().setCurrentVersionNo(2);
                    return new AiInvocationResult<>(conflict("活跃用户以完成任务为准。"), 1, 2, 3, "test");
                });
        assertEquals("审稿引文无法定位到本次提交的资料摘录",
                assertThrows(IllegalStateException.class, () -> service.recheck(scenario.request())).getMessage());
        assertEquals("前置章节已采用其他版本：basics",
                assertThrows(IllegalArgumentException.class, () -> service.recheck(scenario.request())).getMessage());
        scenario.source().setCurrentVersionNo(4);
        assertEquals("待复验章稿已采用其他版本：methods",
                assertThrows(IllegalArgumentException.class, () -> service.recheck(scenario.request())).getMessage());
        verifyNoInteractions(firstDrafts);
    }

    private DependencyScenario dependencyScenario() {
        var book = pinnedBook(new PrerequisiteVersion("basics", 101, 3));
        var plans = service.preview(book).chapters();
        when(sessions.selectById(11)).thenReturn(confirmed(11, 101, plans.get(0).plan()));
        when(sessions.selectById(12)).thenReturn(confirmed(12, 102, plans.get(1).plan()));
        var source = DraftDetailDTO.builder().draftId(101).sourceSessionId(11).userId(7).currentVersionNo(4)
                .content("🧪\n活跃用户以完成任务为准。\n以下为例。").build();
        var target = DraftDetailDTO.builder().draftId(102).sourceSessionId(12).userId(7).currentVersionNo(1)
                .content("本例沿用旧定义，活跃用户按登录统计。").build();
        when(articles.getDraftDetail(101)).thenReturn(CommonResult.success(source));
        when(articles.getDraftDetail(102)).thenReturn(CommonResult.success(target));
        UserContext.setUser(UserInfo.builder().userId("7").build());
        return new DependencyScenario(new RecheckChapterRequest(book, "methods", 12, 2, 102, 1,
                List.of(new PrerequisiteExcerpt("basics", 101, 4, 3, 16))), source, target);
    }

    private static Assessment conflict(String quote) {
        return new Assessment(List.of(new ClaimAssessment("活跃用户按登录统计。", SupportStatus.INSUFFICIENT,
                "前置章按完成任务统计。", List.of(new Quote("chapter:basics", quote)))));
    }

    private record DependencyScenario(RecheckChapterRequest request, DraftDetailDTO source, DraftDetailDTO target) {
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
