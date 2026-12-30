package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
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
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static com.putl.agentservice.client.task.PromptText.notebookJson;
import static com.putl.agentservice.client.task.PromptText.prettyJson;

@Component
@RequiredArgsConstructor
public class DiscussionChatTask implements ModelTask<DiscussionChatTask.Input, AgentAssistantMessage> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;
    private final AgentMessageAssembler messages;

    public record Input(List<AgentMessageDO> messages, NotebookSummary notebook, AgentModelSelection selection,
                        AtomicReference<ModelTarget> affinity, View view) implements ModelTask.Options {
        @Override
        public String instructions() {
            return view.instructions();
        }
    }

    public record View(String instructions, List<String> facts, List<ToolDescription> tools, DraftReadObservation draft) {}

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
        ModelRequest.Builder builder = requests.chat(0.2, templates.load(PromptTemplates.DISCUSSION_CHAT) + "\n\n可用工具能力：\n"
                        + prettyJson(input.view().tools().stream()
                                .map(spec -> new Description(spec.name(), spec.description()))
                                .toList()) + examples(input.view().tools()));
        builder.addUserMessage("当前记事本数据:\n" + notebookJson(input.notebook()));
        if (input.view().draft() != null) {
            builder.addUserMessage("当前稿件读取结果，仅供本轮参考：\n" + prettyJson(input.view().draft()));
        }
        input.view().facts().forEach(builder::addUserMessage);
        messages.toArticleMessages(input.messages()).forEach(builder::addMessage);
        return builder.build();
    }

    private record Description(String name, String description) {}

    // 只示范本轮可用的操作，避免把其他阶段的工具带入只读或检索后的上下文。
    private static String examples(List<ToolDescription> tools) {
        StringBuilder examples = new StringBuilder();
        for (var tool : tools) {
            if (WritingTool.SAVE_WRITING_PLAN.matches(tool.name())) {
                examples.append("""

                        用户要求创建或保存计划时，按下例发起确认。markdown 要写出本次真实主题、读者、各节要点和例子：
                        <agent_preview>请确认这份写作计划。</agent_preview>
                        <agent_final>{"messageType":"tool_call","content":"请确认这份写作计划。","toolCall":{"name":"save_writing_plan","markdown":"## 写作目标\\n读者与目标\\n## 结构\\n各节要点与例子"}}</agent_final>
                        """);
            } else if (WritingTool.START_ARTICLE_DRAFT.matches(tool.name())) {
                examples.append("""

                        已有计划且用户本轮明确要求生成首稿时：
                        <agent_preview>请确认按计划生成首稿。</agent_preview>
                        <agent_final>{"messageType":"tool_call","content":"请确认按计划生成首稿。","toolCall":{"name":"start_article_draft"}}</agent_final>
                        """);
            }
        }
        return examples.toString();
    }

    @Override
    public AgentAssistantMessage parseResponse(String rawText) {
        return parser.parseConversation(rawText);
    }
}
