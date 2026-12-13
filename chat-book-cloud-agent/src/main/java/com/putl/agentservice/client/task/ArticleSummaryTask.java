package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.putl.agentservice.client.task.PromptText.text;

@Component
@RequiredArgsConstructor
public class ArticleSummaryTask implements ModelTask<ArticleSummaryTask.Input, ArticleSummaryResponse> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;

    public record Input(String title, String content) {}

    @Override
    public String taskCode() {
        return "article_summary";
    }

    @Override
    public ModelRequest createRequest(Input input) {
        return requests.optimize(0.1, templates.load(PromptTemplates.ARTICLE_SUMMARY))
                .addUserMessage(buildSummaryPrompt(input))
                .build();
    }

    @Override
    public ArticleSummaryResponse parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, ArticleSummaryResponse.class);
    }

    private String buildSummaryPrompt(Input input) {
        return "当前标题:\n"
                + text(input.title())
                + "\n\n当前正文:\n"
                + text(input.content())
                + "\n\n请输出文章摘要 JSON。";
    }
}
