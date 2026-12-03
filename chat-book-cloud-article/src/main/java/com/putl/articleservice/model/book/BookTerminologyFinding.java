package com.putl.articleservice.model.book;

/** UTF-16 左闭右开区间，定位到指定草稿版本的原始 Markdown。 */
public record BookTerminologyFinding(Code code, String chapterId, Integer draftId, Integer versionNo,
                                     String termId, String text, int startOffset, int endOffset) {
    public enum Code {
        UNDECLARED_TERM, DEPRECATED_TERM_FORM
    }
}
