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
                    ? "本轮任务是记录写作讨论。outline 仅记录用户提出或明确认可的结构；"
                        + "尚未讨论结构时保持为空。summary 记录已达成的共识和下一项待讨论的内容。"
                    : "本轮任务是跟踪草稿编辑。更新 editingTargets 和 summary，记录最新修改要求与完成进度。";
        }
    }

    @Override
    public String taskCode() {
        return "notebook_summarize";
    }

    @Override
    public ModelRequest createRequest(Input input) {
        return requests.notebook(0.1, templates.load(PromptTemplates.NOTEBOOK_SUMMARY))
                .addUserMessage(buildNotebookPrompt(input))
                .build();
    }

    @Override
    public NotebookSummary parseResponse(String rawText) {
        return parser.parseJsonObject(rawText, NotebookSummary.class);
    }

    private String buildNotebookPrompt(Input input) {
        String plan = input.writing().plan() == null ? "" :
                "\n\n当前用户可编辑计划 JSON:\n" + prettyJson(input.writing().plan());
        return "当前 notebook JSON:\n"
                + notebookJson(input.notebook())
                + plan
                + "\n\n会话记录:\n"
                + messages.toTranscript(input.messages())
                + "\n\n请输出更新后的 notebook JSON。";
    }
}
