package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class EditingChatTask extends AbstractModelTask<AgentAssistantMessage> {

    public EditingChatTask(AgentModelProperties properties,
                               ModelRequestFactory requestFactory,
                               PromptTemplateService promptTemplateService,
                               AgentMessageAssembler agentMessageAssembler,
                               ModelResponseParser aiResponseParser) {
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
    public ModelRequest createRequest(ModelTaskContext context) {
        ModelRequest.Builder builder = newRequest(
                chatModel(),
                chatMaxTokens(),
                0.2,
                loadTemplate(PromptTemplates.EDITING_CHAT));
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

    private Map<String, String> buildDraftSnapshot(ModelTaskContext context) {
        Map<String, String> draftSnapshot = new LinkedHashMap<>();
        draftSnapshot.put("title", text(context.getCurrentTitle()));
        draftSnapshot.put("summary", text(context.getCurrentSummary()));
        draftSnapshot.put("content", text(context.getCurrentContent()));
        return draftSnapshot;
    }
}
