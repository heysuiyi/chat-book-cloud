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
                                .toList()) + examples(input.view()));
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
    private static String examples(View view) {
        StringBuilder examples = new StringBuilder();
        for (var tool : view.tools()) {
            if (WritingTool.SAVE_WRITING_PLAN.matches(tool.name())) {
                examples.append("""

                        用户要求创建或保存计划时，按下例调用工具。markdown 要写出本次真实主题、读者、各节要点和例子：
                        <agent_preview>我来整理这份写作计划。</agent_preview>
                        <agent_final>{"messageType":"tool_call","content":"我来整理这份写作计划。","toolCall":{"name":"save_writing_plan","markdown":"## 写作目标\\n读者与目标\\n## 结构\\n各节要点与例子"}}</agent_final>
                        """);
            } else if (WritingTool.START_ARTICLE_DRAFT.matches(tool.name())) {
                examples.append("""

                        已有计划且用户本轮明确要求生成首稿时：
                        <agent_preview>我来按计划生成首稿。</agent_preview>
                        <agent_final>{"messageType":"tool_call","content":"我来按计划生成首稿。","toolCall":{"name":"start_article_draft"}}</agent_final>
                        """);
            } else if (WritingTool.PRECISE_EDIT_DRAFT.matches(tool.name())) {
                examples.append("""

                        用户委托替换、删改一句或一段时，调用精确修改工具。原文逐字取自稿件或作者引用，替换文本按用户要求填写。
                        <agent_preview>我来修改指定段落。</agent_preview>
                        <agent_final>{"messageType":"tool_call","content":"我来修改指定段落。","toolCall":{"name":"precise_edit_draft","originalText":"要修改的原文","replacement":"改写后的文字"}}</agent_final>
                        """);
                if (view.draft() != null) examples.append("本轮已读取稿件。依据摘录和用户要求提交修改，禁止再次读取。\n");
            } else if (WritingTool.REVIEW_DRAFT.matches(tool.name())) {
                examples.append("""

                        用户明确要求审稿时：
                        <agent_final>{"messageType":"tool_call","content":"我来审阅当前稿件。","toolCall":{"name":"review_draft"}}</agent_final>
                        """);
            } else if (WritingTool.PUBLISH_DRAFT.matches(tool.name())) {
                examples.append("""

                        用户要求发布或送审时，提交已保存版本，服务端会检查发布信息：
                        <agent_final>{"messageType":"tool_call","content":"我来提交已保存的版本。","toolCall":{"name":"publish_article_draft"}}</agent_final>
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
