package com.putl.agentservice.draft;

import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.FirstDraftSection.Issue.Code;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SectionDraftQualityTest {

    @Test
    void acceptsSubheadingsAndLeavesHeadingsInsideCodeAndQuotationsAlone() {
        var draft = new ArticleDraftResult("测试标题", "", """
                ### 子标题

                正文。

                ~~~~markdown
                # 代码示例
                带下划线的标题
                ===
                ~~~~

                > ## 来源标题
                """.replace("\n", "\r\n"));
        assertTrue(SectionDraftQuality.check(draft).isEmpty());
    }

    @Test
    void reportsActualAtxAndSetextHeadingsInBodyCoordinates() {
        var draft = new ArticleDraftResult("测试标题", "", "# 一级\n\n二级\n----\n\n正文。");
        var issues = SectionDraftQuality.check(draft);
        assertEquals(List.of(Code.HEADING_LEVEL, Code.HEADING_LEVEL),
                issues.stream().map(issue -> issue.code()).toList());
        assertEquals(List.of(1, 3), issues.stream().map(issue -> issue.bodyLine()).toList());
    }

    @Test
    void detectsAWholeBlockThatAbsorbsTheNextSectionHeading() {
        var draft = new ArticleDraftResult("测试标题", "", "正文。\n\n```markdown\n## 未闭合的围栏");
        var issue = SectionDraftQuality.check(draft).get(0);
        assertEquals(Code.OPEN_BLOCK, issue.code());
        assertEquals(3, issue.bodyLine());
    }

    @Test
    void requiresPlainSingleLineTitlesAndBodyContent() {
        assertEquals(Code.INVALID_TITLE,
                SectionDraftQuality.check(new ArticleDraftResult("**加粗标题**", "", "正文。")).get(0).code());
        assertEquals(List.of(Code.INVALID_TITLE, Code.EMPTY_BODY),
                SectionDraftQuality.check(null).stream().map(issue -> issue.code()).toList());
    }
}
