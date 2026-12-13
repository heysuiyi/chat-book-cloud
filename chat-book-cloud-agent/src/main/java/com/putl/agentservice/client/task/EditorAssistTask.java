package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.vo.EditorAssistResponse;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.putl.agentservice.client.task.PromptText.prettyJson;
import static com.putl.agentservice.client.task.PromptText.text;

@Component
@RequiredArgsConstructor
public class EditorAssistTask implements ModelTask<EditorAssistTask.Input, EditorAssistResponse> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;
    private final AgentMessageAssembler messages;

    public record Input(String instruction, String title, String summary, String content,
                        List<AgentMessageDO> messages, NotebookSummary notebook, WritingPlan plan,
                        List<ToolDescription> tools) {}

    @Override
    public String taskCode() {
        return "article_editor_assist";
    }

    @Override
    public ModelRequest createRequest(Input input) {
        String prompt = templates.load(PromptTemplates.EDITOR_ASSIST);
        if (!input.tools().isEmpty()) {
            prompt += "\n调用选区工具时，result 置空。在 toolCall 对象中写入 name 和 parameters 列出的各个字段。\n"
                    + prettyJson(input.tools());
        }
        var request = requests.optimize(0.2, prompt);
        if (input.notebook() != null) {
            request.addUserMessage("创作会话摘要，仅作参考：\n" + prettyJson(input.notebook()));
        }
        if (input.plan() != null) {
            request.addUserMessage("当前创作计划，仅作参考：\n" + prettyJson(input.plan()));
        }
        messages.toArticleMessages(input.messages()).forEach(request::addMessage);
        return request.addUserMessage(buildPrompt(input)).build();
    }

    @Override
    public EditorAssistResponse parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, EditorAssistResponse.class);
    }

    private String buildPrompt(Input input) {
        return "编辑指令:\n"
                + text(input.instruction())
                + "\n\n当前标题:\n"
                + text(input.title())
                + "\n\n当前摘要:\n"
                + text(input.summary())
                + "\n\n当前正文:\n"
                + text(input.content())
                + "\n\n请基于以上上下文输出固定 JSON。";
    }
}
