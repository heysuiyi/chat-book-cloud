package com.putl.articleservice.model.book;

import java.util.List;
import java.util.Map;

/** 书稿清单的版本和引用检查，问题按章节顺序返回。 */
public record BookManuscriptCheck(boolean ready, Map<String, String> termRevisions, List<Issue> issues,
                                  List<BookTerminologyFinding> terminologyFindings,
                                  List<BookChapterEvidence> chapterEvidence, List<BookFactConflict> factConflicts) {

    public enum Code {
        DRAFT_UNAVAILABLE, DRAFT_VERSION_CHANGED, DRAFT_EMPTY,
        TERM_MISSING, TERM_CHANGED, CHAPTER_MISSING, CHAPTER_ORDER, CHAPTER_CHANGED, CHAPTER_RECHECK_REQUIRED, SOURCE_CHANGED,
        EVIDENCE_REVIEW_REQUIRED, FACT_VERSION_CHANGED, FACT_ANCHOR_MISMATCH, FACT_VALUE_MISSING
    }

    public record Issue(Code code, String chapterId, String referenceId, String expected, String actual) {
    }
}
