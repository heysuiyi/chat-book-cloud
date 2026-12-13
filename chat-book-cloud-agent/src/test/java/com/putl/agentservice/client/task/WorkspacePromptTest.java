package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.workspace.WritingTool;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspacePromptTest {
    private final PromptTemplateLoader prompts = new PromptTemplateLoader();

    @Test
    void chatOnlyDescribesSelectedToolsAndSendsWorkspaceFactsAsUserData() {
        var task = new DiscussionChatTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), prompts, new AgentMessageAssembler());
        var operation = WritingTool.UPDATE_WRITING_PLAN;
        var spec = new ToolDescription(operation.id(), operation.description(), Map.of());
        var view = new DiscussionChatTask.View(null, List.of("计划状态数据"), List.of(spec), null);
        var context = new DiscussionChatTask.Input(List.of(), null, null, null, view);

        var request = task.createRequest(context);

        assertThat(request.getSystemPrompt()).contains(spec.name(), spec.description())
                .doesNotContain("计划状态数据", WritingTool.PRECISE_EDIT_DRAFT.id(), WritingTool.REVISE_DRAFT.id());
        assertThat(request.getMessages()).anySatisfy(message -> {
            assertThat(message.getRole()).isEqualTo(ModelRequest.Role.USER);
            assertThat(message.getContent()).isEqualTo("计划状态数据");
        });
        assertThat(task.createRequest(new DiscussionChatTask.Input(List.of(), null, null, null,
                new DiscussionChatTask.View(null, List.of(), List.of(), null))).getSystemPrompt())
                .doesNotContain(WritingTool.UPDATE_WRITING_PLAN.id());
    }

    @Test
    void editorReceivesTheToolSpecificationOnlyForAnAuthorizedSelection() {
        var task = new EditorAssistTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), prompts, new AgentMessageAssembler());
        var spec = new ToolDescription(WritingTool.PRECISE_EDIT_DRAFT.id(), "仅修改选区",
                Map.of("originalText", "原文", "replacement", "替换文本"));
        var context = new EditorAssistTask.Input("", "", "", "", List.of(), null, null, List.of(spec));

        assertThat(task.createRequest(context).getSystemPrompt())
                .contains(spec.name(), spec.description(), "originalText", "replacement");
        assertThat(task.createRequest(new EditorAssistTask.Input("", "", "", "", List.of(), null, null, List.of())).getSystemPrompt())
                .doesNotContain(spec.name(), "originalText", "replacement");
    }
}
