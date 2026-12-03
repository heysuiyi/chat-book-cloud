package com.putl.articleservice.service;

import com.putl.articleservice.model.book.BookManuscript.Chapter;
import com.putl.articleservice.model.book.BookManuscript.Term;
import com.putl.articleservice.model.book.BookManuscript.TermReference;
import com.putl.articleservice.model.book.BookTerminologyFinding;
import com.putl.articleservice.model.book.BookTerminologyFinding.Code;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 扫描作者配置过的词形，只记录每种词形在该章的首次命中。 */
final class BookTerminologyCheck {

    private static final String IDENTIFIER_CHAR = "[A-Za-z0-9_$]";

    private final List<Form> forms = new ArrayList<>();

    BookTerminologyCheck(List<Term> glossary) {
        for (Term term : glossary) {
            if (term.deprecatedForms().stream().anyMatch(form -> form.equals(term.name()) || term.canonicalForms().contains(form))) {
                throw new IllegalArgumentException("同一个术语的规范词形不能同时标为停用");
            }
            addForm(term.termId(), term.name(), Code.UNDECLARED_TERM);
            term.canonicalForms().forEach(value -> addForm(term.termId(), value, Code.UNDECLARED_TERM));
            term.deprecatedForms().forEach(value -> addForm(term.termId(), value, Code.DEPRECATED_TERM_FORM));
        }
    }

    List<BookTerminologyFinding> find(Chapter chapter, String markdown) {
        if (forms.isEmpty()) {
            return List.of();
        }
        Set<String> declared = chapter.terms().stream().map(TermReference::termId).collect(Collectors.toSet());
        List<BookTerminologyFinding> findings = new ArrayList<>();
        for (Form form : forms) {
            if (form.code() == Code.UNDECLARED_TERM && declared.contains(form.termId())) {
                continue;
            }
            var match = form.pattern().matcher(markdown);
            if (match.find()) {
                findings.add(new BookTerminologyFinding(form.code(), chapter.chapterId(), chapter.draftId(),
                        chapter.versionNo(), form.termId(), match.group(), match.start(), match.end()));
            }
        }
        findings.sort(Comparator.comparingInt(BookTerminologyFinding::startOffset));
        return findings;
    }

    private void addForm(String termId, String literal, Code code) {
        if (literal.isBlank()) {
            throw new IllegalArgumentException("共享术语的词形不能为空");
        }
        String left = isIdentifierChar(literal.charAt(0)) ? "(?<!" + IDENTIFIER_CHAR + ")" : "";
        String right = isIdentifierChar(literal.charAt(literal.length() - 1)) ? "(?!" + IDENTIFIER_CHAR + ")" : "";
        forms.add(new Form(termId, code, Pattern.compile(left + Pattern.quote(literal) + right)));
    }

    private boolean isIdentifierChar(char value) {
        return value >= 'A' && value <= 'Z' || value >= 'a' && value <= 'z'
                || value >= '0' && value <= '9' || value == '_' || value == '$';
    }

    private record Form(String termId, Code code, Pattern pattern) {
    }
}
