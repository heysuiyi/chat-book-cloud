package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ChatPreviewDecoder;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.workspace.WritingTool;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspacePromptTest {
    private final PromptTemplateLoader prompts = new PromptTemplateLoader();
    private final DiscussionChatTask task = new DiscussionChatTask(new ModelRequestFactory(new AgentModelProperties()),
            new ModelResponseParser(), prompts, new AgentMessageAssembler());

    @Test
    void everyToolSelectionKeepsOneVisibleCopyAndOnlyExamplesForThatTool() {
        for (var tool : WritingTool.values()) {
            var spec = new ToolDescription(tool.id(), tool.description(), Map.of());
            var view = new DiscussionChatTask.View(null, List.of(), List.of(spec), null);
            var prompt = task.prepare(new DiscussionChatTask.Input(List.of(), null, null, null, view)).getSystemPrompt();
            assertThat(prompt).as(tool.id()).contains(tool.id()).doesNotContain("agent_preview");
            var replies = prompt.lines().filter(line -> line.startsWith("<agent_final>"))
                    .map(this::streamExample).toList();
            assertThat(replies).filteredOn(AgentAssistantMessage::isUpdateNotebook).singleElement()
                    .satisfies(note -> assertThat(note.getMessageType()).isEqualTo("text"));
            assertThat(replies).filteredOn(reply -> "interactive_form".equals(reply.getMessageType()))
                    .singleElement().satisfies(form -> assertThat(form.getPayload().getQuestions())
                            .hasSize(2).extracting("id").doesNotHaveDuplicates());
            for (var reply : replies) {
                if (reply.isUpdateNotebook() || reply.getPayload() != null) continue;
                var call = reply.getToolCall();
                assertThat(call.name()).isEqualTo(tool.id());
                if (tool == WritingTool.UPDATE_WRITING_PLAN) {
                    assertThat(call.basePlanVersion()).isEqualTo(3);
                    assertThat(call.markdown()).contains("\n## 练习");
                }
            }
        }
    }

    private AgentAssistantMessage streamExample(String raw) {
        var message = task.parseResponse(raw);
        var visible = new StringBuilder();
        var stream = new ChatPreviewDecoder(visible::append);
        raw.chars().forEach(value -> stream.accept(String.valueOf((char) value)));
        assertThat(stream.mode()).isEqualTo("final_content");
        assertThat(visible.toString()).isNotBlank().isEqualTo(message.getContent());
        return message;
    }

    @Test
    void chatOnlyDescribesSelectedToolsAndSendsWorkspaceFactsAsUserData() {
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
                .doesNotContain(WritingTool.UPDATE_WRITING_PLAN.id(), WritingTool.SAVE_WRITING_PLAN.id(),
                        WritingTool.START_ARTICLE_DRAFT.id());
    }

    @Test
    void onlyOffersEditAndSubmissionExamplesForWritableDrafts() {
        var tools = List.of(WritingTool.PRECISE_EDIT_DRAFT, WritingTool.REVIEW_DRAFT, WritingTool.PUBLISH_DRAFT);
        var view = new DiscussionChatTask.View(null, List.of(), tools.stream().map(tool ->
                new ToolDescription(tool.id(), tool.description(), Map.of())).toList(), null);
        var prompt = task.createRequest(new DiscussionChatTask.Input(List.of(), null, null, null, view)).getSystemPrompt();
        assertThat(prompt).contains("\"originalText\"", "\"replacement\"").doesNotContain("save_writing_plan");
        for (var tool : tools) {
            var name = "\"name\":\"" + tool.id() + "\"";
            int marker = prompt.lastIndexOf(name);
            assertThat(marker).isPositive();
            var example = task.parseResponse(prompt.substring(prompt.lastIndexOf("<agent_final>", marker),
                    prompt.indexOf("</agent_final>", marker) + "</agent_final>".length()));
            assertThat(example.getToolCall().name()).isEqualTo(tool.id());
        }
    }

    @Test
    void planExampleProvidesUsableMarkdownAndLeavesApprovalToTheSelectedMode() {
        var save = WritingTool.SAVE_WRITING_PLAN;
        var view = new DiscussionChatTask.View(null, List.of(), List.of(
                new ToolDescription(save.id(), save.description(), Map.of())), null);
        var prompt = task.createRequest(new DiscussionChatTask.Input(List.of(), null, null, null, view)).getSystemPrompt();
        assertThat(prompt).contains("TOOL_RESULT").doesNotContain(WritingTool.START_ARTICLE_DRAFT.id());
        var example = task.parseResponse(prompt.substring(prompt.lastIndexOf("<agent_final>"),
                prompt.lastIndexOf("</agent_final>") + "</agent_final>".length()));
        assertThat(example.getToolCall().name()).isEqualTo(save.id());
        var plan = PlanDocumentService.forWriting(example.getToolCall().markdown());
        assertThat(plan.goal()).isEqualTo("写好开头");
        assertThat(plan.outline()).containsExactly("结构选择", "修改练习");
        assertThat(example.getContent()).doesNotContain("确认", "已保存");
    }
}
