package com.putl.articleservice.service;

import com.putl.articleservice.controller.BookManuscriptController;
import com.putl.articleservice.mapper.ArticleBookEditionMapper;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.entity.ArticleBookEditionDO;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.model.book.BookManuscript;
import com.putl.articleservice.model.book.BookManuscript.Chapter;
import com.putl.articleservice.model.book.BookManuscript.ChapterReference;
import com.putl.articleservice.model.book.BookManuscript.Term;
import com.putl.articleservice.model.book.BookManuscript.TermReference;
import com.putl.articleservice.model.book.BookManuscriptCheck.Code;
import com.putl.articleservice.model.book.BookManuscriptCheck.Issue;
import com.putl.articleservice.model.book.BookTerminologyFinding;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.exception.GlobalExceptionHandler;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BookManuscriptServiceTest {

    private static final Term OLD_KEY = new Term("idempotency-key", "幂等键", "按 orderId 去重。");
    private static final Term NEW_KEY = new Term("idempotency-key", "幂等键", "按 eventId 去重。");
    private final ArticleDraftMapper drafts = mock(ArticleDraftMapper.class);
    private final ArticleBookEditionMapper editions = mock(ArticleBookEditionMapper.class);
    private final BookManuscriptService books = new BookManuscriptService(drafts, editions);
    private final ArticleDraftDO overview = draft(101, 1, "说明消息生产、投递和消费。\n");
    private final ArticleDraftDO consumer = draft(102, 2, "消费者按 orderId 去重。\n");
    private final ArticleDraftDO retry = draft(103, 3, "重试沿用原 orderId。\n");

    @BeforeEach
    void loadAdoptedDraftsInUnrelatedDatabaseOrder() {
        when(drafts.selectList(any())).thenReturn(List.of(retry, overview, consumer));
    }

    @AfterEach
    void clearAuthor() {
        UserContext.remove();
    }

    @Test
    void changingTheSharedTermMarksOnlyChaptersThatPinIt() {
        String oldRevision = termRevision(OLD_KEY);
        var original = plan(OLD_KEY, oldRevision, 2, 2);
        assertTrue(books.check(7, original).ready());

        var amended = books.check(7, plan(NEW_KEY, oldRevision, 2, 2));
        String newRevision = amended.termRevisions().get(NEW_KEY.termId());
        assertFalse(amended.ready());
        assertEquals(List.of(
                new Issue(Code.TERM_CHANGED, "consumer", NEW_KEY.termId(), oldRevision, newRevision),
                new Issue(Code.TERM_CHANGED, "retry", NEW_KEY.termId(), oldRevision, newRevision)), amended.issues());
        assertThrows(IllegalArgumentException.class, () -> books.freeze(7, plan(NEW_KEY, oldRevision, 2, 2)));
        verify(editions, never()).insert(any(ArticleBookEditionDO.class));
    }

    @Test
    void changingTheAdoptedChapterVersionRequiresTheDependentChapterToRefreshItsPin() {
        String revision = termRevision(OLD_KEY);
        consumer.setCurrentVersionNo(5);
        assertEquals(List.of(new Issue(Code.DRAFT_VERSION_CHANGED, "consumer", "102", "2", "5")),
                books.check(7, plan(OLD_KEY, revision, 2, 2)).issues());
        assertEquals(List.of(new Issue(Code.CHAPTER_CHANGED, "retry", "consumer", "102@2", "102@5")),
                books.check(7, plan(OLD_KEY, revision, 5, 2)).issues());
        assertTrue(books.check(7, plan(OLD_KEY, revision, 5, 5)).ready());
    }

    @Test
    void reportsForwardMissingAndUnownedReferences() {
        var original = plan(OLD_KEY, termRevision(OLD_KEY), 2, 2);
        var chapters = original.chapters();
        var reordered = new BookManuscript(original.bookId(), original.title(), List.of(),
                List.of(chapters.get(2), chapters.get(1)));
        when(drafts.selectList(any())).thenReturn(List.of(retry));

        var result = books.check(7, reordered);

        assertEquals(List.of(Code.TERM_MISSING, Code.CHAPTER_ORDER, Code.DRAFT_UNAVAILABLE, Code.TERM_MISSING),
                result.issues().stream().map(Issue::code).toList());
        var missingDependency = new BookManuscript(original.bookId(), original.title(), original.glossary(),
                List.of(chapters.get(2)));
        assertEquals(List.of(Code.CHAPTER_MISSING),
                books.check(7, missingDependency).issues().stream().map(Issue::code).toList());
    }

    @Test
    void downloadsTheOriginalManifestAndByteIdenticalMarkdownAfterDraftsAdvance() throws Exception {
        var manuscript = plan(OLD_KEY, termRevision(OLD_KEY), 2, 2);
        when(editions.insert(any(ArticleBookEditionDO.class))).thenReturn(1);
        var edition = books.freeze(7, manuscript);
        var saved = ArgumentCaptor.forClass(ArticleBookEditionDO.class);
        verify(editions).insert(saved.capture());
        when(editions.selectOne(any())).thenReturn(saved.getValue());
        byte[] bytes = books.download(7, edition.editionId());
        String markdown = new String(bytes, StandardCharsets.UTF_8);
        assertTrue(markdown.indexOf("## 消息概览") < markdown.indexOf("## 消费幂等"));
        assertTrue(markdown.indexOf("## 消费幂等") < markdown.indexOf("## 重试"));
        assertTrue(markdown.contains("### 幂等键\n\n按 orderId 去重。"));
        assertEquals(edition.sha256(), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));

        consumer.setContent("消费者按 eventId 去重。\n");
        consumer.setCurrentVersionNo(5);
        assertFalse(books.check(7, manuscript).ready());
        assertArrayEquals(bytes, new BookManuscriptService(drafts, editions).download(7, edition.editionId()));
        assertEquals(edition, books.getEdition(7, edition.editionId()));

        var mvc = MockMvcBuilders.standaloneSetup(new BookManuscriptController(books))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(get("/article/book/editions/{id}/markdown", edition.editionId()))
                .andExpect(status().isUnauthorized());
        UserContext.setUser(UserInfo.builder().userId("7").build());
        mvc.perform(post("/article/book/check").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtil.toJsonString(manuscript)))
                .andExpect(status().isOk());
        mvc.perform(get("/article/book/editions/{id}/markdown", edition.editionId()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentType("text/markdown;charset=UTF-8"))
                .andExpect(content().bytes(bytes));
    }

    @Test
    void locatesUndeclaredAndDeprecatedFormsWithoutMatchingPartsOfIdentifiers() {
        var term = new Term("idempotency-key", "幂等键", "按 eventId 去重。",
                List.of("eventId", "event.id"), List.of("orderId"));
        String revision = termRevision(term);
        overview.setContent("忽略 eventIdCache、_eventId、$orderId、orderId_old 和 eventXid。\n");
        consumer.setContent("📨先按eventId去重，旧实现曾按orderId去重；再次提到 orderId。\n");
        retry.setContent("复用幂等键（event.id）。\n");
        BookManuscript original = plan(term, revision, 2, 2);
        var manuscript = new BookManuscript(original.bookId(), original.title(), original.glossary(), List.of(
                original.chapters().get(0), original.chapters().get(1),
                new Chapter("retry", "重试", 103, 3, null, original.chapters().get(2).prerequisites())));

        var result = books.check(7, manuscript);

        assertTrue(result.ready());
        assertEquals(List.of(
                finding(BookTerminologyFinding.Code.DEPRECATED_TERM_FORM, "consumer", consumer, "orderId"),
                finding(BookTerminologyFinding.Code.UNDECLARED_TERM, "retry", retry, "幂等键"),
                finding(BookTerminologyFinding.Code.UNDECLARED_TERM, "retry", retry, "event.id")),
                result.terminologyFindings());
        when(editions.insert(any(ArticleBookEditionDO.class))).thenReturn(1);
        var edition = books.freeze(7, manuscript);
        assertEquals(result.terminologyFindings(), edition.terminologyFindings());
    }

    @Test
    void ignoresTerminologyInUnavailableOrDifferentlyVersionedDrafts() {
        var term = new Term("idempotency-key", "幂等键", "按 eventId 去重。", List.of(), List.of("orderId"));
        String revision = termRevision(term);
        consumer.setCurrentVersionNo(4);
        when(drafts.selectList(any())).thenReturn(List.of(overview, consumer));

        var result = books.check(7, plan(term, revision, 2, 2));

        assertEquals(List.of(Code.DRAFT_VERSION_CHANGED, Code.DRAFT_UNAVAILABLE), result.issues().stream().map(Issue::code).toList());
        assertTrue(result.terminologyFindings().isEmpty());
    }

    @Test
    void keepsLegacyTermFingerprintsAndDecodesAnEditionWithoutTerminologyFindings() throws Exception {
        String termJson = "{\"termId\":\"idempotency-key\",\"name\":\"幂等键\",\"definition\":\"按 orderId 去重。\"}";
        String legacyHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(termJson.getBytes(StandardCharsets.UTF_8)));
        assertEquals(legacyHash, termRevision(OLD_KEY));

        var stored = new ArticleBookEditionDO();
        stored.setManifestJson("""
                {"editionId":"old","formatVersion":"markdown-v1","sha256":"original",
                 "manuscript":{"bookId":"queue","title":"消息队列实践","glossary":[],"chapters":[]},
                 "termRevisions":{}}
                """);
        when(editions.selectOne(any())).thenReturn(stored);
        assertEquals("original", books.getEdition(7, "old").sha256());
        assertEquals(List.of(), books.getEdition(7, "old").terminologyFindings());
    }

    @Test
    void rejectsAnAmbiguousTerminologyConfiguration() {
        var term = new Term("idempotency-key", "幂等键", "按 eventId 去重。", List.of("eventId"), List.of("eventId"));
        assertThrows(IllegalArgumentException.class, () -> termRevision(term));
    }

    @Test
    void normalizesTheOrderOfTermFormsWithoutIgnoringRuleChanges() {
        var first = new Term("idempotency-key", "幂等键", "定义。", List.of("event.id", "eventId"), List.of("orderId"));
        var reordered = new Term("idempotency-key", "幂等键", "定义。",
                List.of("eventId", "幂等键", "event.id", "eventId"), List.of("orderId"));
        var changed = new Term("idempotency-key", "幂等键", "定义。", List.of("eventId", "event.id"), List.of("legacyId"));

        assertEquals(termRevision(first), termRevision(reordered));
        assertNotEquals(termRevision(first), termRevision(changed));
    }

    private BookTerminologyFinding finding(BookTerminologyFinding.Code code, String chapter, ArticleDraftDO draft, String text) {
        int offset = draft.getContent().indexOf(text);
        return new BookTerminologyFinding(code, chapter, draft.getId(), draft.getCurrentVersionNo(), OLD_KEY.termId(),
                text, offset, offset + text.length());
    }

    private String termRevision(Term term) {
        var seed = new BookManuscript("queue", "消息队列实践", List.of(term),
                List.of(new Chapter("overview", "消息概览", 101, 1, null, null)));
        return books.check(7, seed).termRevisions().get(term.termId());
    }

    private BookManuscript plan(Term term, String revision, int consumerVersion, int retryPrerequisite) {
        var refs = List.of(new TermReference(term.termId(), revision));
        return new BookManuscript("queue", "消息队列实践", List.of(term), List.of(
                new Chapter("overview", "消息概览", 101, 1, null, null),
                new Chapter("consumer", "消费幂等", 102, consumerVersion, refs, null),
                new Chapter("retry", "重试", 103, 3, refs,
                        List.of(new ChapterReference("consumer", 102, retryPrerequisite)))));
    }

    private ArticleDraftDO draft(int id, int version, String body) {
        return ArticleDraftDO.builder().id(id).userId(7).currentVersionNo(version).content(body).build();
    }
}
