package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.vo.DraftRewriteTurn;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.putl.agentservice.client.task.PromptText.json;

@Component
@RequiredArgsConstructor
public class DraftRewriteReviewTask implements ModelTask<DraftRewriteTurn, DraftRewriteTurn.Review> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;

    @Override
    public String taskCode() {
        return "draft_edit_review";
    }

    @Override
    public ModelRequest createRequest(DraftRewriteTurn input) {
        return requests.optimize(0.1, 2500, templates.load(PromptTemplates.DRAFT_REWRITE_REVIEW))
                .schema(TaskSchemas.rewriteReview()).addUserMessage(json(input))
                .build();
    }

    @Override
    public DraftRewriteTurn.Review parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, DraftRewriteTurn.Review.class);
    }
}
