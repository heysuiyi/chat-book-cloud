package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.vo.EditorAssistResponse;
import org.springframework.stereotype.Component;

@Component
public class EditorAssistTask extends AbstractModelTask<EditorAssistResponse> {

    public EditorAssistTask(AgentModelProperties properties,
                                   ModelRequestFactory requestFactory,
                                   PromptTemplateService promptTemplateService,
                                   AgentMessageAssembler agentMessageAssembler,
                                   ModelResponseParser aiResponseParser) {
        super(properties, requestFactory, promptTemplateService, agentMessageAssembler, aiResponseParser);
    }

    @Override
    public String taskCode() {
        return "article_editor_assist";
    }

    @Override
    public ModelRequest createRequest(ModelTaskContext context) {
        String prompt = loadTemplate(PromptTemplates.EDITOR_ASSIST);
        if (!context.getWorkspaceTools().isEmpty()) {
            prompt += "\n调用选区工具时，result 置空。在 toolCall 对象中写入 name 和 parameters 列出的各个字段。\n"
                    + prettyJson(context.getWorkspaceTools());
        }
        var request = newRequest(
                optimizeModel(),
                optimizeMaxTokens(),
                0.2,
                prompt);
        if (context.getNotebookSummary() != null) {
            request.addUserMessage("创作会话摘要，仅作参考：\n" + prettyJson(context.getNotebookSummary()));
        }
        if (context.getWritingPlan() != null) {
            request.addUserMessage("当前创作计划，仅作参考：\n" + prettyJson(context.getWritingPlan()));
        }
        agentMessageAssembler.toArticleMessages(context.getMessages()).forEach(request::addMessage);
        return request.addUserMessage(buildPrompt(context)).build();
    }

    @Override
    public EditorAssistResponse parseResponse(String rawText) {
        return aiResponseParser.parseJsonObject(rawText, EditorAssistResponse.class);
    }

    private String buildPrompt(ModelTaskContext context) {
        return "编辑指令:\n"
                + text(context.getInstruction())
                + "\n\n当前标题:\n"
                + text(context.getCurrentTitle())
                + "\n\n当前摘要:\n"
                + text(context.getCurrentSummary())
                + "\n\n当前正文:\n"
                + text(context.getCurrentContent())
                + "\n\n请基于以上上下文输出固定 JSON。";
    }
}
