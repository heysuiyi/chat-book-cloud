package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.putl.agentservice.client.task.PromptText.notebookJson;
import static com.putl.agentservice.client.task.PromptText.prettyJson;

@Component
@RequiredArgsConstructor
public class NotebookSummaryTask implements ModelTask<NotebookSummaryTask.Input, NotebookSummary> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;
    private final AgentMessageAssembler messages;

    public record Input(List<AgentMessageDO> messages, NotebookSummary notebook, WritingNotebook writing,
                        AgentModelSelection selection) implements ModelTask.Options {
        @Override
        public String instructions() {
            return writing.mode() == NotebookMode.CHAT
                    ? "讨论阶段侧重写作目标、读者和约束。尚未认可的提纲留在待确认事项中。"
                    : "编辑阶段保留写作目标，更新 editingTargets 和 summary，区分待改要求和已保存改动。";
        }
    }

    @Override
    public String taskCode() {
        return "notebook_summarize";
    }

    @Override
    public ModelRequest createRequest(Input input) {
        return requests.notebook(0.1, templates.load(PromptTemplates.NOTEBOOK_SUMMARY))
                .schema(TaskSchemas.notebook()).addUserMessage(buildNotebookPrompt(input))
                .build();
    }

    @Override
    public NotebookSummary parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, NotebookSummary.class);
    }

    private String buildNotebookPrompt(Input input) {
        return """
                {"notebook":%s,"plan":%s,"messages":%s}
                """.formatted(notebookJson(input.notebook()), prettyJson(input.writing().plan()),
                messages.toTranscript(input.messages()));
    }
}
