package com.putl.agentservice.draft;

import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue.Code;
import org.commonmark.node.Heading;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

final class SectionDraftQuality {

    private static final Parser MARKDOWN = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build();

    private SectionDraftQuality() {
    }

    static List<Issue> check(ArticleDraftResult draft) {
        String title = draft == null || draft.getTitle() == null ? "" : draft.getTitle().strip();
        String body = draft == null ? null : draft.getContent();
        List<Issue> issues = new ArrayList<>();
        if (!StringUtils.hasText(title) || title.lines().count() != 1) {
            issues.add(invalidTitle());
        }
        if (!StringUtils.hasText(body)) {
            issues.add(new Issue(Code.EMPTY_BODY, null, "补写本节正文。"));
        }
        if (!issues.isEmpty()) return List.copyOf(issues);

        // 加上下一节的同级标题，验证当前正文在装配后不会把它吞进尚未闭合的块。
        String prefix = markdown(title, body) + "\n\n";
        long nextHeadingLine = prefix.lines().count();
        Node document = MARKDOWN.parse(prefix + "## 下一节");
        Node first = document.getFirstChild();
        if (!(first instanceof Heading heading) || heading.getLevel() != 2
                || !(heading.getFirstChild() instanceof Text text) || text.getNext() != null || !title.equals(text.getLiteral())) {
            issues.add(invalidTitle());
        }
        boolean boundaryFound = false;
        for (Node node = first.getNext(); node != null; node = node.getNext()) {
            if (!(node instanceof Heading heading) || heading.getLevel() > 2) continue;
            int lineIndex = node.getSourceSpans().get(0).getLineIndex();
            if (lineIndex == nextHeadingLine) {
                boundaryFound = true;
            } else {
                issues.add(new Issue(Code.HEADING_LEVEL, lineIndex - 1, "节内标题从三级开始，请删除重复标题或降低层级。"));
            }
        }
        if (!boundaryFound) {
            var tail = document.getLastChild();
            Integer line = tail == first ? null : tail.getSourceSpans().get(0).getLineIndex() - 1;
            issues.add(new Issue(Code.OPEN_BLOCK, line, "闭合正文末尾的代码块或 HTML 块，使下节标题保持独立。"));
        }
        return List.copyOf(issues);
    }

    static String markdown(String title, String body) {
        return "## " + title + "\n\n" + body;
    }

    private static Issue invalidTitle() {
        return new Issue(Code.INVALID_TITLE, null, "用单行纯文本作为节标题，去掉 Markdown 格式。");
    }
}
