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

import static com.putl.agentservice.client.task.PromptText.prettyJson;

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
        return requests.optimize(0.2, templates.load(PromptTemplates.DRAFT_POLISH))
                .schema(TaskSchemas.article()).addUserMessage(prettyJson(input))
                .build();
    }

    @Override
    public ArticleDraftResult parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, ArticleDraftResult.class);
    }
}
