package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftRewriteTurn;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.putl.agentservice.client.task.PromptText.json;

@Component
@RequiredArgsConstructor
public class DraftRewriteCandidateTask implements ModelTask<DraftRewriteTurn, ArticleDraftResult> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;

    @Override
    public String taskCode() {
        return "draft_edit_step";
    }

    @Override
    public ModelRequest createRequest(DraftRewriteTurn input) {
        return requests.optimize(0.2, templates.article(PromptTemplates.DRAFT_REWRITE_CANDIDATE))
                .schema(TaskSchemas.article()).addUserMessage(json(input))
                .build();
    }

    @Override
    public ArticleDraftResult parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, ArticleDraftResult.class);
    }
}
