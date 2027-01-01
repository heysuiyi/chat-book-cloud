package com.putl.agentservice.client.task;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.ModelTool;
import com.putl.agentservice.client.engine.response.ModelOutput;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.tool.WebSearch;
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

import java.util.ArrayList;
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

    public record View(String instructions, List<String> facts, List<ToolDescription> tools,
                       DraftReadObservation draft, ToolDescription internalRead) {
        public View(String instructions, List<String> facts, List<ToolDescription> tools, DraftReadObservation draft) {
            this(instructions, facts, tools, draft, null);
        }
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
        String prompt = templates.load(PromptTemplates.DISCUSSION_CHAT);
        var visible = view.tools().stream().map(ToolDescription::definition).toList();
        var definitions = new ArrayList<>(visible);
        if (view.internalRead() != null) definitions.add(view.internalRead().definition());
        if (definitions.isEmpty()) prompt += "\n本轮没有可调用的工具。";
        if (view.draft() != null) {
            prompt += "\n本轮已尝试读稿，不再读取。PARTIAL 仅覆盖摘录范围，UNAVAILABLE 表示无可用原文。"
                    + "若仍缺少修改所需的原句，请用户贴出相应段落。";
        }
        ModelRequest.Builder builder = requests.chat(0.2, prompt)
                .tools(definitions, definitions.isEmpty() ? "" : textTools(visible, view));
        builder.addUserMessage("当前记事本\n" + notebookJson(input.notebook()));
        if (view.draft() != null) {
            builder.addUserMessage("本轮稿件摘录\n" + prettyJson(view.draft()));
        }
        view.facts().forEach(builder::addUserMessage);
        messages.toArticleMessages(input.messages()).forEach(builder::addMessage);
        return builder.build();
    }

    private record Description(String name, String description,
                               @JsonInclude(JsonInclude.Include.NON_EMPTY) JsonNode required) {}

    private static String textTools(List<ModelTool> visible, View view) {
        var tools = visible.stream().map(tool ->
                new Description(tool.name(), tool.description(), tool.parameters().path("required"))).toList();
        return """
                本轮用一对 agent_final 标签包住唯一的工具 JSON，标签外不加文字。messageType 用 tool_call，
                toolCall.name 用目录名称，实参直接放在 toolCall 内，required 列出的字段必须填写。
                """ + "<tools>\n" + prettyJson(tools) + "\n</tools>\n" + examples(view);
    }

    // 只示范本轮可用的操作，避免把其他阶段的工具带入只读或检索后的上下文。
    private static String examples(View view) {
        StringBuilder examples = new StringBuilder();
        if (view.internalRead() != null) {
            examples.append("""
                    内部读取只返回以下请求
                    <agent_final>{"messageType":"read_current_draft"}</agent_final>
                    """);
        }
        for (var tool : view.tools()) {
            if (WebSearch.TOOL_NAME.equals(tool.name())) {
                examples.append("""
                        内部检索示例
                        <agent_final>{"messageType":"tool_call","toolCall":{"name":"web_search","instruction":"公开检索词"}}</agent_final>
                        """);
            } else if (WritingTool.SAVE_WRITING_PLAN.matches(tool.name())) {
                examples.append("""
                        用户说“帮我保存一份面向新手的写作计划，讲怎么写好开头”。示例
                        <agent_final>{"messageType":"tool_call","content":"我来整理这份写作计划。","toolCall":{"name":"save_writing_plan","markdown":"# 写好开头\\n读者为刚开始写作的人。\\n## 结构选择\\n用通勤迟到的例子比较场景开头和提问开头。\\n## 修改练习\\n删去铺垫，让第一句出现具体问题。"}}</agent_final>
                        """);
            } else if (WritingTool.UPDATE_WRITING_PLAN.matches(tool.name())) {
                examples.append("""
                        已读到第 3 版完整计划，只有标题和一节。用户要求在末尾增加练习。示例
                        <agent_final>{"messageType":"tool_call","content":"我来补上练习。","toolCall":{"name":"update_writing_plan","basePlanVersion":3,"markdown":"# 写好开头\\n## 场景开头\\n从一次迟到讲起。\\n## 练习\\n把抽象描述改成一个具体场景。"}}</agent_final>
                        """);
            } else if (WritingTool.START_ARTICLE_DRAFT.matches(tool.name())) {
                examples.append("""
                        已有计划，用户说“按计划写出全文”。示例
                        <agent_final>{"messageType":"tool_call","content":"我来按计划生成首稿。","toolCall":{"name":"start_article_draft"}}</agent_final>
                        """);
            } else if (WritingTool.PRECISE_EDIT_DRAFT.matches(tool.name())) {
                examples.append("""
                        用户要求把原文“天已经放晴了。”改成“雨停了。”示例
                        <agent_final>{"messageType":"tool_call","content":"我来替换这句话。","toolCall":{"name":"precise_edit_draft","originalText":"天已经放晴了。","replacement":"雨停了。"}}</agent_final>
                        """);
            } else if (WritingTool.REVIEW_DRAFT.matches(tool.name())) {
                examples.append("""
                        用户说“帮我审稿，检查事实依据”。示例
                        <agent_final>{"messageType":"tool_call","content":"我来核对稿件中的事实。","toolCall":{"name":"review_draft"}}</agent_final>
                        """);
            } else if (WritingTool.PUBLISH_DRAFT.matches(tool.name())) {
                examples.append("""
                        用户说“把已保存的版本提交审核”。示例
                        <agent_final>{"messageType":"tool_call","content":"我来提交已保存的版本。","toolCall":{"name":"publish_article_draft"}}</agent_final>
                        """);
            }
        }
        return examples.isEmpty() ? "" : "<examples>\n" + examples + "</examples>";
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
