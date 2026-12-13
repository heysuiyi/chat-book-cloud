package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.tool.DraftTools;
import com.putl.agentservice.tool.PlanTools;
import com.putl.agentservice.tool.WritingTool;
import online.putl.harness.runtime.tool.Tool;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspacePromptTest {
    private final PromptTemplateService prompts = new PromptTemplateService(new PromptTemplateLoader());

    @Test
    void chatOnlyDescribesSelectedToolsAndSendsWorkspaceFactsAsUserData() {
        var task = new DiscussionChatTask(new AgentModelProperties(), new ModelRequestFactory(), prompts,
                new AgentMessageAssembler(), new ModelResponseParser());
        var spec = WritingTool.UPDATE_WRITING_PLAN.spec();
        var context = ModelTaskContext.builder().workspaceFacts(List.of("计划状态数据"))
                .workspaceTools(List.of(spec)).build();

        var request = task.createRequest(context);

        assertThat(request.getSystemPrompt()).contains(spec.name(), spec.description())
                .doesNotContain("计划状态数据", DraftTools.PRECISE_EDIT_DRAFT, DraftTools.REVISE_DRAFT);
        assertThat(request.getMessages()).anySatisfy(message -> {
            assertThat(message.getRole()).isEqualTo(ModelRequest.Role.USER);
            assertThat(message.getContent()).isEqualTo("计划状态数据");
        });
        assertThat(task.createRequest(ModelTaskContext.builder().build()).getSystemPrompt())
                .doesNotContain(PlanTools.UPDATE_WRITING_PLAN);
    }

    @Test
    void editorReceivesTheToolSpecificationOnlyForAnAuthorizedSelection() {
        var task = new EditorAssistTask(new AgentModelProperties(), new ModelRequestFactory(), prompts,
                new AgentMessageAssembler(), new ModelResponseParser());
        var spec = new Tool.Spec(DraftTools.PRECISE_EDIT_DRAFT, "仅修改选区",
                Map.of("originalText", "原文", "replacement", "替换文本"));
        var context = ModelTaskContext.builder().workspaceTools(List.of(spec)).build();

        assertThat(task.createRequest(context).getSystemPrompt())
                .contains(spec.name(), spec.description(), "originalText", "replacement");
        assertThat(task.createRequest(ModelTaskContext.builder().build()).getSystemPrompt())
                .doesNotContain(spec.name(), "originalText", "replacement");
    }
}
