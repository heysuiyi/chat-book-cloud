package com.putl.agentservice.client.task;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelTool;
import com.putl.agentservice.client.task.DiscussionChatTask.View;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.WritingTool;
import online.putl.harness.runtime.tool.Tool;

import java.util.ArrayList;
import java.util.List;

import static com.putl.agentservice.client.task.PromptText.json;

/** 原生调用和兼容目录共用本轮定义。内部读稿在兼容协议中是独立消息类型。 */
final class ChatToolPrompt {
    private ChatToolPrompt() {}

    static void configure(ModelRequest.Builder builder, View view) {
        var visible = view.tools().stream().map(tool -> definition(tool, view.hasPlan())).toList();
        var definitions = new ArrayList<>(visible);
        if (view.internalRead() != null) definitions.add(definition(view.internalRead(), view.hasPlan()));
        builder.tools(definitions, definitions.isEmpty() ? "" : textTools(visible, view));
    }

    // 模型填写业务参数，执行时通过 Harness 的私有输入交付，避免工具观察记录稿件正文。
    private static ModelTool definition(Tool.Spec spec, boolean hasPlan) {
        var schema = TaskSchemas.tool(spec.name(), hasPlan);
        return new ModelTool(spec.name(), spec.description(), schema);
    }

    private record Description(String name, String description,
                               @JsonInclude(JsonInclude.Include.NON_EMPTY) JsonNode required) {}

    private static String textTools(List<ModelTool> visible, View view) {
        if (visible.isEmpty()) return examples(view);
        var tools = visible.stream().map(tool ->
                new Description(tool.name(), tool.description(), tool.parameters().path("required"))).toList();
        return """
                调用目录中的工具时，使用 agent_final 格式。messageType 用 tool_call，toolCall.name 用目录名称。
                实参直接放在 toolCall 内，填全 required 列出的字段。示例仅演示格式，参数取自本轮。
                """ + "<tools>\n" + json(tools) + "\n</tools>\n" + examples(view);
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
                        <agent_final>{"messageType":"tool_call","toolCall":{"name":"web_search","instruction":"城市绿道 建设公告"}}</agent_final>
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
                examples.append(view.hasPlan() ? """
                        作者要求按已保存的计划写出全文
                        <agent_final>{"messageType":"tool_call","content":"我来按计划生成首稿。","toolCall":{"name":"start_article_draft"}}</agent_final>
                        """ : """
                        没有已保存的计划，作者要求直接写一篇给新手的开头写作指南
                        <agent_final>{"messageType":"tool_call","content":"我来写这篇指南。","toolCall":{"name":"start_article_draft","markdown":"# 怎样写好开头\\n面向写作新手。\\n## 场景开头\\n用假设的通勤场景举例。\\n## 修改练习\\n删掉无关的铺垫。"}}</agent_final>
                        """);
            } else if (WritingTool.PRECISE_EDIT_DRAFT.matches(tool.name())) {
                examples.append("""
                        用户要求把原文“天已经放晴了。”改成“雨停了。”示例
                        <agent_final>{"messageType":"tool_call","content":"我来替换这句话。","toolCall":{"name":"precise_edit_draft","originalText":"天已经放晴了。","replacement":"雨停了。"}}</agent_final>
                        """);
            } else if (WritingTool.REVISE_DRAFT.matches(tool.name())) {
                examples.append("""
                        作者委托润色整篇并保留结构
                        <agent_final>{"messageType":"tool_call","content":"我来润色全文。","toolCall":{"name":"revise_draft","editMode":"POLISH","instruction":"保留结构、事实和引文，精简重复表达，改善段落衔接。"}}</agent_final>
                        """);
            } else if (WritingTool.REVIEW_DRAFT.matches(tool.name())) {
                examples.append("""
                        作者要求审稿，未提供资料
                        <agent_final>{"messageType":"tool_call","content":"我来标出缺少依据的陈述。","toolCall":{"name":"review_draft"}}</agent_final>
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
}
