package com.putl.articleservice.model.book;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Objects;

/** 书稿清单。章节顺序及每章引用的术语和前置章节版本由作者确认。 */
public record BookManuscript(String bookId, String title, List<Term> glossary, List<Chapter> chapters,
                             @JsonInclude(JsonInclude.Include.NON_EMPTY) List<SourceRevision> sources) {

    public BookManuscript {
        glossary = snapshot(glossary);
        chapters = snapshot(chapters);
        sources = snapshot(sources);
    }

    public BookManuscript(String bookId, String title, List<Term> glossary, List<Chapter> chapters) {
        this(bookId, title, glossary, chapters, List.of());
    }

    public record Term(String termId, String name, String definition,
                       @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> canonicalForms,
                       @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> deprecatedForms) {
        public Term {
            canonicalForms = sortedForms(canonicalForms).stream().filter(form -> !form.equals(name)).toList();
            deprecatedForms = sortedForms(deprecatedForms);
        }

        public Term(String termId, String name, String definition) {
            this(termId, name, definition, List.of(), List.of());
        }

        private static List<String> sortedForms(List<String> values) {
            return snapshot(values).stream().distinct().sorted().toList();
        }
    }

    public record Chapter(String chapterId, String title, Integer draftId, Integer versionNo,
                          List<TermReference> terms, List<ChapterReference> prerequisites,
                          @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FactObservation> facts) {
        public Chapter {
            terms = snapshot(terms);
            prerequisites = snapshot(prerequisites);
            facts = snapshot(facts);
        }

        public Chapter(String chapterId, String title, Integer draftId, Integer versionNo,
                       List<TermReference> terms, List<ChapterReference> prerequisites) {
            this(chapterId, title, draftId, versionNo, terms, prerequisites, List.of());
        }
    }

    /** 作者确认的数值事实，口径和单位由清单统一命名。区间指向原始 Markdown。 */
    public record FactObservation(String factId, String scope, String unit, String value, Integer versionNo,
                                  Integer startOffset, Integer endOffset, String quote) {
    }

    public record TermReference(String termId, String revision) {
    }

    public record ChapterReference(String chapterId, Integer draftId, Integer versionNo) {
    }

    /** 已登记的共享来源及本书希望采用的版本。 */
    public record SourceRevision(String sourceId, String version) {
    }

    private static <T> List<T> snapshot(List<T> values) {
        if (values == null) {
            return List.of();
        }
        if (values.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("书稿清单不得包含空条目");
        }
        return List.copyOf(values);
    }
}
