package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.AiResponseParser;
import com.putl.agentservice.client.engine.request.ArticleAiRequest;
import com.putl.agentservice.client.engine.request.ArticleAiRequestFactory;
import com.putl.agentservice.client.engine.ArticleAiContext;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.constants.PromptTemplateConstants;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import org.springframework.stereotype.Component;


@Component
public class ArticleLearnTask extends AbstractAnthropicArticleAiTask<AgentAssistantMessage> {

    public ArticleLearnTask(AgentModelProperties properties,
                            ArticleAiRequestFactory requestFactory,
                            com.putl.agentservice.client.engine.request.PromptTemplateService promptTemplateService,
                            AgentMessageAssembler agentMessageAssembler,
                            AiResponseParser aiResponseParser) {
        super(properties, requestFactory, promptTemplateService, agentMessageAssembler, aiResponseParser);
    }

    @Override
    public String taskCode() {
        return "article_learn";
    }

    @Override
    public boolean supportsStreaming() {
        return true;
    }

    @Override
    public ArticleAiRequest createRequest(ArticleAiContext context) {
        ArticleAiRequest.Builder builder = newRequest(
                chatModel(),
                chatMaxTokens(),
                0.2,
                loadTemplate(PromptTemplateConstants.ARTICLE_LEARN));
        builder.addUserMessage("当前记事本数据:\n" + prettyJson(normalizeNotebook(context.getNotebookSummary())));
        if (context.getWritingPlan() != null) {
            builder.addUserMessage("当前写作计划数据:\n" + prettyJson(context.getWritingPlan()));
        }
        agentMessageAssembler.toArticleMessages(context.getMessages()).forEach(builder::addMessage);
        return builder.build();
    }

    @Override
    public AgentAssistantMessage parseResponse(String rawText) {
        return aiResponseParser.parseStructuredChat(rawText);
    }
}
