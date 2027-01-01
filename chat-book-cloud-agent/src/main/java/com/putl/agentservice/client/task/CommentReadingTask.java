package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.interactionservice.api.dto.CommentReading;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CommentReadingTask implements ModelTask<String, CommentReading.Answer> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;

    @Override
    public String taskCode() {
        return "article_reading";
    }

    @Override
    public ModelRequest createRequest(String input) {
        return requests.chat(0.2, templates.load(PromptTemplates.COMMENT_READING))
                .schema(TaskSchemas.comment()).addUserMessage(input).build();
    }

    @Override
    public CommentReading.Answer parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, CommentReading.Answer.class);
    }
}
