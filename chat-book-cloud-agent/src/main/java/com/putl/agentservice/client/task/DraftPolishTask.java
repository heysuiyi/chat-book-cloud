package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.putl.agentservice.client.task.PromptText.text;

@Component
@RequiredArgsConstructor
public class DraftPolishTask implements ModelTask<DraftPolishTask.Input, ArticleDraftResult> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;

    public record Input(String title, String summary, String content, String instruction) {}

    @Override
    public String taskCode() {
        return "article_optimize";
    }

    @Override
    public ModelRequest createRequest(Input input) {
        return requests.optimize(0.2, templates.load(PromptTemplates.DRAFT_POLISH)
                        + "\n\n当前为写作状态，本轮任务为单次润色。只调整用户指定的措辞和范围，保留其他内容。")
                .addUserMessage(buildOptimizePrompt(input))
                .build();
    }

    @Override
    public ArticleDraftResult parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, ArticleDraftResult.class);
    }

    private String buildOptimizePrompt(Input input) {
        return "优化指令:\n"
                + text(input.instruction())
                + "\n\n当前标题:\n"
                + text(input.title())
                + "\n\n当前摘要:\n"
                + text(input.summary())
                + "\n\n当前正文 Markdown:\n"
                + text(input.content())
                + "\n\n请基于以上内容输出优化后的完整 JSON。";
    }
}
