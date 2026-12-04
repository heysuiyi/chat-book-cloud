package com.putl.articleservice.service;

import com.putl.articleservice.api.validation.NumericFactAnchor;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.model.book.BookFactConflict;
import com.putl.articleservice.model.book.BookFactConflict.Occurrence;
import com.putl.articleservice.model.book.BookManuscript.Chapter;
import com.putl.articleservice.model.book.BookManuscript.FactObservation;
import com.putl.articleservice.model.book.BookManuscriptCheck.Code;
import com.putl.articleservice.model.book.BookManuscriptCheck.Issue;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class BookFactCheck {

    private BookFactCheck() {
    }

    static List<BookFactConflict> find(List<Chapter> chapters, Map<Integer, ArticleDraftDO> drafts, List<Issue> issues) {
        Map<FactKey, List<Occurrence>> groups = new LinkedHashMap<>();
        for (Chapter chapter : chapters) {
            String markdown = drafts.get(chapter.draftId()).getContent();
            for (FactObservation fact : chapter.facts().stream().distinct().toList()) {
                if (valid(chapter, markdown, fact, issues)) {
                    var key = new FactKey(fact.factId(), fact.scope(), fact.unit());
                    groups.computeIfAbsent(key, unused -> new ArrayList<>()).add(new Occurrence(chapter.chapterId(),
                            chapter.draftId(), chapter.versionNo(), fact.startOffset(), fact.endOffset(),
                            fact.quote(), fact.value()));
                }
            }
        }
        return groups.entrySet().stream().filter(entry -> disagreesAcrossDrafts(entry.getValue()))
                .map(entry -> new BookFactConflict(entry.getKey().factId(), entry.getKey().scope(), entry.getKey().unit(),
                        List.copyOf(entry.getValue())))
                .toList();
    }

    private static boolean valid(Chapter chapter, String markdown, FactObservation fact, List<Issue> issues) {
        if (!StringUtils.hasText(fact.factId()) || !StringUtils.hasText(fact.scope()) || !StringUtils.hasText(fact.unit())
                || !NumericFactAnchor.isDecimal(fact.value())
                || fact.versionNo() == null || fact.versionNo() <= 0) {
            throw new IllegalArgumentException("数值事实须提供事实 ID、口径、单位、十进制值和章稿版本");
        }
        if (!Objects.equals(fact.versionNo(), chapter.versionNo())) {
            issues.add(new Issue(Code.FACT_VERSION_CHANGED, chapter.chapterId(), fact.factId(),
                    fact.versionNo().toString(), chapter.versionNo().toString()));
            return false;
        }
        if (!NumericFactAnchor.matchesQuote(markdown, fact.startOffset(), fact.endOffset(), fact.quote())) {
            issues.add(new Issue(Code.FACT_ANCHOR_MISMATCH, chapter.chapterId(), fact.factId(), fact.quote(), null));
            return false;
        }
        if (!NumericFactAnchor.containsValue(markdown, fact.startOffset(), fact.endOffset(), fact.value())) {
            issues.add(new Issue(Code.FACT_VALUE_MISSING, chapter.chapterId(), fact.factId(), fact.value(), null));
            return false;
        }
        return true;
    }

    private static boolean disagreesAcrossDrafts(List<Occurrence> occurrences) {
        return occurrences.stream().map(Occurrence::draftId).distinct().limit(2).count() > 1
                && occurrences.stream().map(Occurrence::value)
                .map(value -> new BigDecimal(value.replace('−', '-')).stripTrailingZeros()).distinct().limit(2).count() > 1;
    }

    private record FactKey(String factId, String scope, String unit) {
    }
}
