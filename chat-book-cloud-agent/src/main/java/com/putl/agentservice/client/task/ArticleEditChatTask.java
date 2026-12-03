package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.AiResponseParser;
import com.putl.agentservice.client.engine.request.ArticleAiRequest;
import com.putl.agentservice.client.engine.request.ArticleAiRequestFactory;
import com.putl.agentservice.client.engine.ArticleAiContext;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.constants.PromptTemplateConstants;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class ArticleEditChatTask extends AbstractAnthropicArticleAiTask<AgentAssistantMessage> {

    public ArticleEditChatTask(AgentModelProperties properties,
                               ArticleAiRequestFactory requestFactory,
                               PromptTemplateService promptTemplateService,
                               AgentMessageAssembler agentMessageAssembler,
                               AiResponseParser aiResponseParser) {
        super(properties, requestFactory, promptTemplateService, agentMessageAssembler, aiResponseParser);
    }

    @Override
    public String taskCode() {
        return "article_edit_chat";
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
                loadTemplate(PromptTemplateConstants.ARTICLE_EDIT));
        builder.addUserMessage("当前记事本数据:\n" + prettyJson(normalizeNotebook(context.getNotebookSummary()))
                + "\n\n当前草稿数据:\n" + prettyJson(buildDraftSnapshot(context)));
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

    private Map<String, String> buildDraftSnapshot(ArticleAiContext context) {
        Map<String, String> draftSnapshot = new LinkedHashMap<>();
        draftSnapshot.put("title", text(context.getCurrentTitle()));
        draftSnapshot.put("summary", text(context.getCurrentSummary()));
        draftSnapshot.put("content", text(context.getCurrentContent()));
        return draftSnapshot;
    }
}
