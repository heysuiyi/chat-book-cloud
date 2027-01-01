package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelOutput;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.workspace.WritingTool;
import lombok.RequiredArgsConstructor;
import online.putl.harness.runtime.tool.Tool;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static com.putl.agentservice.client.task.PromptText.json;
import static com.putl.agentservice.client.task.PromptText.notebookData;

@Component
@RequiredArgsConstructor
public class DiscussionChatTask implements ModelTask<DiscussionChatTask.Input, AgentAssistantMessage> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;
    private final AgentMessageAssembler messages;

    public record Input(List<AgentMessageDO> messages, AgentModelSelection selection,
                        AtomicReference<ModelTarget> affinity, View view) implements ModelTask.Options {
        @Override
        public String instructions() {
            return view.instructions();
        }
    }

    public record View(String instructions, List<String> facts, List<Tool.Spec> tools,
                       DraftReadObservation draft, Tool.Spec internalRead, boolean hasPlan, boolean searched) {
        public View(String instructions, List<String> facts, List<Tool.Spec> tools, DraftReadObservation draft) {
            this(instructions, facts, tools, draft, null, false, false);
        }

        boolean allowsForm() {
            return tools.stream().anyMatch(tool -> WritingTool.REVISE_DRAFT.matches(tool.name())
                    || WritingTool.PRECISE_EDIT_DRAFT.matches(tool.name())
                    || WritingTool.PROJECT_REVISION.matches(tool.name()));
        }
    }

    public static String notebookFact(NotebookSummary notebook) {
        var data = notebookData(notebook);
        return data.isEmpty() ? "" : "当前记事本\n" + data;
    }

    public Integer outputTokens() {
        return requests.chatOutputTokens();
    }

    @Override
    public String taskCode() {
        return "article_discuss";
    }

    @Override
    public boolean supportsStreaming() {
        return true;
    }

    @Override
    public ModelRequest createRequest(Input input) {
        var view = input.view();
        var builder = requests.chat(0.2, responseFormat(view));
        ChatToolPrompt.configure(builder, view);
        if (view.draft() != null) {
            builder.addUserMessage("本轮稿件摘录\n" + json(view.draft()));
        }
        view.facts().forEach(builder::addUserMessage);
        return builder.addMessages(messages.toArticleMessages(input.messages())).build();
    }

    private String responseFormat(View view) {
        if (view.searched()) return "本轮只返回一份直接给用户的正文，不附带结构化回复或工具调用。";

        String prompt = templates.load(PromptTemplates.DISCUSSION_CHAT);
        if (view.allowsForm()) prompt += "\n\n" + templates.load(PromptTemplates.DISCUSSION_FORM);
        if (view.draft() != null) {
            prompt += "\n\n本轮已经读稿，不再读取。" + switch (view.draft().status()) {
                case FOUND -> "以本次版本原文为准，核对作者指定的位置。";
                case PARTIAL -> "仅看到了摘录范围。不能据此判断全文，目标在范围外时请作者贴出相应原文。";
                case UNAVAILABLE -> "没有可用原文。需要原句时请作者贴出目标段落。";
            };
        }
        return prompt + (view.tools().isEmpty() && view.internalRead() == null
                ? "\n\n本轮没有可调用的工具。"
                : "\n\n执行操作只调用一个可用工具，不同时更新记事本或提问。有专用调用通道时直接使用，正文不写调用参数。");
    }

    @Override
    public AgentAssistantMessage parseOutput(ModelOutput output) {
        return parser.parseConversationOutput(output);
    }

    @Override
    public AgentAssistantMessage parseResponse(String rawText) {
        return parser.parseConversation(rawText);
    }
}
