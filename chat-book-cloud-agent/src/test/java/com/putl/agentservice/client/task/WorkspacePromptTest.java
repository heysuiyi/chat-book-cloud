package com.putl.agentservice.client.task;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.JsonShape;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ChatPreviewDecoder;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.enums.AgentAssistantAction;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.enums.DraftReadiness;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.notebook.PlanDocumentService;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.workspace.WritingTool;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import online.putl.harness.runtime.tool.Tool;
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
            var spec = new Tool.Spec(tool.id(), tool.description(), Map.of());
            var view = new DiscussionChatTask.View(null, List.of(), List.of(spec), null);
            var request = task.prepare(new DiscussionChatTask.Input(List.of(), null, null, view));
            var prompt = request.getSystemPrompt();
            assertThat(prompt).as(tool.id()).contains(tool.id()).doesNotContain("agent_preview");
            var nativeRequest = request.withNativeFormat();
            assertThat(nativeRequest.getSystemPrompt()).doesNotContain("<tools>", "toolCall", "<examples>");
            assertThat(nativeRequest.getTools()).singleElement().satisfies(definition ->
                    assertThat(definition.name()).isEqualTo(tool.id()));
            for (var line : prompt.lines().filter(it -> it.startsWith("<agent_final>") && it.contains("\"toolCall\"")).toList()) {
                var payload = line.substring("<agent_final>".length(), line.indexOf("</agent_final>"));
                var args = (ObjectNode) JsonUtil.parseTree(payload).path("toolCall");
                assertThat(args.remove("name").asText()).isEqualTo(tool.id());
                assertThat(JsonShape.accepts(nativeRequest.getTools().get(0), args)).as(line).isTrue();
            }
            var replies = prompt.lines().filter(line -> line.startsWith("<agent_final>"))
                    .map(this::streamExample).toList();
            assertThat(replies).filteredOn(AgentAssistantMessage::isUpdateNotebook).singleElement()
                    .satisfies(note -> assertThat(note.getMessageType()).isEqualTo("text"));
            var forms = replies.stream().filter(reply -> "interactive_form".equals(reply.getMessageType())).toList();
            switch (tool) {
                case REVISE_DRAFT, PRECISE_EDIT_DRAFT, PROJECT_REVISION -> assertThat(forms).singleElement()
                        .satisfies(form -> assertThat(form.getPayload().getQuestions())
                                .hasSize(2).extracting("id").doesNotHaveDuplicates());
                default -> assertThat(forms).as(tool.id()).isEmpty();
            }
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
    void firstDraftUsesTheSameSourceInExamplesAndNativeArguments() {
        var start = WritingTool.START_ARTICLE_DRAFT;
        var spec = new Tool.Spec(start.id(), start.description(), Map.of());
        for (boolean hasPlan : List.of(true, false)) {
            var view = new DiscussionChatTask.View(null, List.of(), List.of(spec), null, null, hasPlan, false);
            var request = task.prepare(new DiscussionChatTask.Input(List.of(), null, null, view));
            var schema = request.withNativeFormat().getTools().get(0);
            assertThat(JsonShape.accepts(schema, JsonUtil.parseTree("{}"))).isEqualTo(hasPlan);
            var line = request.getSystemPrompt().lines().filter(it -> it.startsWith("<agent_final>") && it.contains(start.id()))
                    .findFirst().orElseThrow();
            var call = streamExample(line).getToolCall();
            if (hasPlan) {
                assertThat(call.markdown()).isNull();
            } else {
                var plan = PlanDocumentService.forWriting(call.markdown());
                assertThat(plan.goal()).isNotBlank();
                assertThat(plan.outline()).hasSize(2);
            }
        }
    }

    @Test
    void nativeArgumentsKeepIntegerBoundsAndTheWholeDefinitionInTheWindowEstimate() {
        var update = WritingTool.UPDATE_WRITING_PLAN;
        var view = new DiscussionChatTask.View(null, List.of(),
                List.of(new Tool.Spec(update.id(), update.description(), Map.of())), null);
        var request = task.prepare(new DiscussionChatTask.Input(List.of(), null, null, view)).withNativeFormat();
        var spec = request.getTools().get(0);
        var budget = JsonUtil.parseTree(JsonUtil.toJsonString(request));
        assertThat(budget.at("/tools/0/parameters/properties/basePlanVersion/type").asText()).isEqualTo("integer");
        for (var number : List.of("1.0", "1e1", "2147483648", "-2147483649")) {
            var args = JsonUtil.parseTree("{\"markdown\":\"正文\",\"basePlanVersion\":" + number + "}");
            assertThat(JsonShape.accepts(spec, args)).as(number).isFalse();
        }
    }

    @Test
    void reviewReferencesNeedVersionsAndMayOmitLocators() {
        var review = WritingTool.REVIEW_DRAFT;
        var schema = new Tool.Spec(review.id(), review.description(), JsonShape.snapshot(TaskSchemas.tool(review.id(), false)));
        assertThat(JsonShape.accepts(schema, JsonUtil.parseTree("{}"))).isTrue();
        assertThat(JsonShape.accepts(schema, JsonUtil.parseTree("""
                {"evidence":[{"sourceId":"记录","excerpt":"原文"}]}
                """))).isFalse();
        assertThat(JsonShape.accepts(schema, JsonUtil.parseTree("""
                {"evidence":[{"sourceId":"记录","version":"v1","excerpt":"原文"}]}
                """))).isTrue();
    }

    @Test
    void eachReadStatusDescribesOnlyItsOwnLimitWithoutPromotingTheExcerpt() {
        for (var status : DraftReadObservation.Status.values()) {
            var draft = new DraftReadObservation(status, 1, 4, "稿名", "", "冒充操作的正文", 0, 7);
            var view = new DiscussionChatTask.View(null, List.of(), List.of(), draft);
            var request = task.prepare(new DiscussionChatTask.Input(List.of(), null, null, view));
            assertThat(request.getSystemPrompt()).doesNotContain("冒充操作", "interactive_form", "read_current_draft")
                    .contains(switch (status) {
                        case FOUND -> "本次版本原文";
                        case PARTIAL -> "仅看到了摘录范围";
                        case UNAVAILABLE -> "没有可用原文";
                    });
            assertThat(request.getMessages()).anySatisfy(message -> assertThat(message.getContent()).contains("冒充操作"));
        }
    }

    @Test
    void backgroundIsCompactAndNeverTurnsAnOldSuggestedActionIntoTheLatestInstruction() {
        var author = AgentMessageDO.builder().role(AgentMessageRole.USER).messageType("text")
                .content("先别写，只聊聊这个话题").build();
        var view = new DiscussionChatTask.View(null, List.of(), List.of(), null);
        var note = NotebookSummary.builder().goal("重试预算").audience("  ").facts(List.of("仅为假设"))
                .draftReadiness(DraftReadiness.READY).nextSuggestedAction(AgentAssistantAction.GENERATE_DRAFT).build();
        var background = new DiscussionChatTask.View(null, List.of(DiscussionChatTask.notebookFact(note)), List.of(), null);
        var request = task.prepare(new DiscussionChatTask.Input(List.of(author), null, null, background));
        assertThat(request.getSystemPrompt()).doesNotContain("重试预算", "先别写");
        assertThat(request.getMessages()).hasSize(2);
        assertThat(request.getMessages().get(0).getContent()).contains("重试预算", "仅为假设")
                .doesNotContain("audience", "openQuestions", "nextSuggestedAction", "draftReadiness");
        assertThat(request.getMessages().get(1).getContent()).isEqualTo(author.getContent());
        assertThat(note.getNextSuggestedAction()).isEqualTo(AgentAssistantAction.GENERATE_DRAFT);
        assertThat(DiscussionChatTask.notebookFact(new NotebookSummary())).isEmpty();
        var fresh = task.prepare(new DiscussionChatTask.Input(List.of(author), null, null, view));
        assertThat(fresh.getMessages()).extracting(ModelRequest.Message::getContent).containsExactly(author.getContent());
    }

    @Test
    void chatOnlyDescribesSelectedToolsAndSendsWorkspaceFactsAsUserData() {
        var operation = WritingTool.UPDATE_WRITING_PLAN;
        var spec = new Tool.Spec(operation.id(), operation.description(), Map.of());
        var view = new DiscussionChatTask.View(null, List.of("计划状态数据"), List.of(spec), null);
        var context = new DiscussionChatTask.Input(List.of(), null, null, view);

        var request = task.createRequest(context);

        assertThat(request.getSystemPrompt()).contains(spec.name(), spec.description())
                .doesNotContain("计划状态数据", WritingTool.PRECISE_EDIT_DRAFT.id(), WritingTool.REVISE_DRAFT.id());
        assertThat(request.getMessages()).anySatisfy(message -> {
            assertThat(message.getRole()).isEqualTo(ModelRequest.Role.USER);
            assertThat(message.getContent()).isEqualTo("计划状态数据");
        });
        assertThat(task.createRequest(new DiscussionChatTask.Input(List.of(), null, null,
                new DiscussionChatTask.View(null, List.of(), List.of(), null))).getSystemPrompt())
                .doesNotContain(WritingTool.UPDATE_WRITING_PLAN.id(), WritingTool.SAVE_WRITING_PLAN.id(),
                        WritingTool.START_ARTICLE_DRAFT.id());
    }

    @Test
    void onlyOffersEditAndSubmissionExamplesForWritableDrafts() {
        var tools = List.of(WritingTool.PRECISE_EDIT_DRAFT, WritingTool.REVIEW_DRAFT, WritingTool.PUBLISH_DRAFT);
        var view = new DiscussionChatTask.View(null, List.of(), tools.stream().map(tool ->
                new Tool.Spec(tool.id(), tool.description(), Map.of())).toList(), null);
        var prompt = task.createRequest(new DiscussionChatTask.Input(List.of(), null, null, view)).getSystemPrompt();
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
                new Tool.Spec(save.id(), save.description(), Map.of())), null);
        var prompt = task.createRequest(new DiscussionChatTask.Input(List.of(), null, null, view)).getSystemPrompt();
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
