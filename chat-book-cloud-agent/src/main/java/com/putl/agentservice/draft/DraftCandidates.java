package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.DraftPolishTask;
import com.putl.agentservice.enums.DraftEditMode;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@RequiredArgsConstructor
class DraftCandidates {
    private final ModelTaskExecutor engine;
    private final DraftPolishTask polish;
    private final ArticleSummaryTask summarize;
    private final DraftRewriteLoop rewrite;

    ArticleDraftResult edit(DraftDetailDTO base, String instruction, DraftEditMode mode) {
        if (mode == DraftEditMode.REWRITE) {
            var original = new ArticleDraftResult(base.getTitle(), base.getSummary(), base.getContent());
            return rewrite.rewrite(original, base.getCurrentVersionNo(), instruction);
        }
        var input = new DraftPolishTask.Input(base.getTitle(), base.getSummary(), base.getContent(), instruction);
        return require(engine.execute(polish, input));
    }

    ArticleSummaryResponse summary(String title, String content) {
        var reply = engine.execute(summarize, new ArticleSummaryTask.Input(title, content));
        return reply == null || reply.getData() == null
                ? ArticleSummaryResponse.builder().summary("").build() : reply.getData();
    }

    static ArticleDraftResult require(AiInvocationResult<ArticleDraftResult> result) {
        var draft = result == null ? null : result.getData();
        String problem = issue(draft);
        if (problem != null) throw new IllegalStateException(problem);
        return draft;
    }

    static String issue(ArticleDraftResult draft) {
        if (draft == null || !StringUtils.hasText(draft.getTitle()) || !StringUtils.hasText(draft.getContent())) {
            return "请返回含有标题和完整正文的候选";
        }
        String title = draft.getTitle();
        return title.codePointCount(0, title.length()) > 255 ? "候选标题不能超过 255 个字符" : null;
    }
}
