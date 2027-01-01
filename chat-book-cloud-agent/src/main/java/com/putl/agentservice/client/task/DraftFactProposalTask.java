package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest.Fact;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.putl.agentservice.client.task.PromptText.json;

@Component
@RequiredArgsConstructor
public class DraftFactProposalTask implements ModelTask<DraftFactProposalTask.Input, DraftFactProposalTask.Assessment> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;

    public static final String RULE_VERSION = "chapter-numeric-facts-v1";

    @Override
    public String taskCode() {
        return "draft_fact_proposal";
    }

    @Override
    public ModelRequest createRequest(Input input) {
        return requests.optimize(0.1, templates.load(PromptTemplates.DRAFT_FACT_PROPOSAL))
                .schema(TaskSchemas.facts()).addUserMessage(json(input)).build();
    }

    @Override
    public Assessment parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, Assessment.class);
    }

    public record Input(String title, String summary, String content, List<Fact> catalogue) {
    }

    public record Assessment(List<Candidate> candidates) {
    }

    public record Candidate(String factId, String scope, String unit, String value, String quote) {
    }
}
