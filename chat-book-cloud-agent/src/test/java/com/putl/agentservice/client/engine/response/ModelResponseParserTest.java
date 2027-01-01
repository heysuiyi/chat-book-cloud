package com.putl.agentservice.client.engine.response;

import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelResponseParserTest {

    private final ModelResponseParser parser = new ModelResponseParser();

    @Test
    void parseJsonObjectShouldStripCodeFence() {
        ArticleDraftResult result = parser.parseJsonObject("""
                ```json
                {"title":"标题","summary":"摘要","content":"正文"}
                ```
                """, ArticleDraftResult.class);

        assertEquals("标题", result.getTitle());
        assertEquals("摘要", result.getSummary());
        assertEquals("正文", result.getContent());
    }

    @Test
    void parseStructuredChatShouldFallbackToTextWhenJsonCannotBeParsed() {
        AgentAssistantMessage message = parser.parseStructuredChat("这是一段普通文本回复");

        assertEquals(AgentMessageTypeConstants.TEXT, message.getMessageType());
        assertEquals("这是一段普通文本回复", message.getContent());
        assertNull(message.getPayload());
    }

    @Test
    void parseStructuredChatShouldReadFinalJsonFromEnvelope() {
        AgentAssistantMessage message = parser.parseStructuredChat("""
                <agent_preview>先看受众</agent_preview>
                <agent_final>{"messageType":"text","content":"先看受众","payload":null}</agent_final>
                """);

        assertEquals(AgentMessageTypeConstants.TEXT, message.getMessageType());
        assertEquals("先看受众", message.getContent());
        assertNull(message.getPayload());
    }

    @Test
    void parseStructuredChatShouldFallbackToEnvelopePreviewWhenFinalJsonIsInvalid() {
        AgentAssistantMessage message = parser.parseStructuredChat("""
                <agent_preview>先看受众</agent_preview>
                <agent_final>{invalid-json}</agent_final>
                """);

        assertEquals(AgentMessageTypeConstants.TEXT, message.getMessageType());
        assertEquals("先看受众", message.getContent());
        assertNull(message.getPayload());
    }

    @Test
    void onlyExplicitTextResultsCanRequestANotebookUpdate() {
        assertTrue(parser.parseConversation("""
                <agent_final>{"messageType":"text","content":"好，面向初学者。","updateNotebook":true}</agent_final>
                """).isUpdateNotebook());
        assertFalse(parser.parseConversation("""
                {"messageType":"text","content":"好的。"}
                """).isUpdateNotebook());
        assertFalse(parser.parseConversation("""
                {"messageType":"unknown_action","content":"好的。","updateNotebook":true}
                """).isUpdateNotebook());
    }

    @Test
    void quotedTruncatedOrMultipleActionsCannotWriteEvenInFullAccessMode() {
        String json = """
                {"messageType":"tool_call","toolCall":{"name":"delete_article_draft"}}
                """.strip();
        String call = "<agent_final>" + json + "</agent_final>";
        String preview = "<agent_preview>我来删除草稿。</agent_preview>";
        for (String raw : new String[]{json, "这是例子 " + json, "前文" + call, call + "后文", call + call,
                "<agent_final>" + json, preview + "另一个操作" + call, preview + preview + call,
                preview + call + call, "<agent_final>" + json + json + "</agent_final>",
                "<agent_final>" + json.replace("tool_call\"", "tool_call\",\"messageType\":\"tool_call\"") + "</agent_final>"}) {
            var reply = parser.parseConversation(raw);
            assertEquals(AgentMessageTypeConstants.TEXT, reply.getMessageType(), raw);
            assertNull(reply.getToolCall(), raw);
            assertFalse(reply.isUpdateNotebook(), raw);
        }
        assertEquals("delete_article_draft", parser.parseConversation(call).getToolCall().name());
        assertEquals("delete_article_draft", parser.parseConversation(preview + "\n" + call).getToolCall().name());
    }

    @Test
    void incompleteToolArgumentsAreNeverReturnedAsAnAnswer() {
        String broken = "{\"messageType\":\"tool_call\",\"toolCall\":{\"name\":\"save_writing_plan\",\"markdown\":\"未公开计划";
        for (String raw : new String[]{broken, "<agent_final>" + broken, "<agent_final>" + broken + "</agent_final>"}) {
            var reply = parser.parseConversation(raw);
            assertNull(reply.getToolCall());
            assertFalse(reply.getContent().contains("未公开计划"));
        }
        String mixed = """
                <agent_final>{"messageType":"tool_call","updateNotebook":true,"toolCall":{"name":"publish_article_draft"}}</agent_final>
                """;
        var reply = parser.parseConversation(mixed);
        assertNull(reply.getToolCall());
        assertFalse(reply.isUpdateNotebook());
    }

    @Test
    void anExampleInProseNeverBecomesAnInstructionOrReplacesTheAnswer() {
        String note = "{\"messageType\":\"text\",\"content\":\"示例\",\"updateNotebook\":true}";
        String explanation = "这个对象中的 content 表示正文。\n" + note;
        assertEquals(explanation, parser.parseConversation(explanation).getContent());
        assertFalse(parser.parseConversation(explanation).isUpdateNotebook());
        assertFalse(parser.parseConversation(note).isUpdateNotebook());
        assertEquals("示例", parser.parseConversation(note).getContent());
        assertEquals("text", parser.parseConversation(
                "{\"messageType\":\"project_candidate\",\"content\":\"请选择资料。\"}").getMessageType());
        assertEquals("text", parser.parseConversation(
                "{\"messageType\":\"interactive_form\",\"payload\":{\"questions\":[{\"type\":\"text_input\",\"label\":\"姓名\"}]}}")
                .getMessageType());
    }

    @Test
    void onlyConversationAcceptsACompleteDraftReadControlEnvelope() {
        String action = "<agent_final>{\"messageType\":\"read_current_draft\"}</agent_final>";

        assertEquals(AgentMessageTypeConstants.READ_CURRENT_DRAFT, parser.parseConversation(action).getMessageType());
        assertEquals(AgentMessageTypeConstants.TEXT, parser.parseStructuredChat(action).getMessageType());
        assertEquals("这次无法读取当前稿件。", parser.parseConversation(action.replace("</agent_final>", "")).getContent());
        assertEquals("正在回复。", parser.parseConversation("<agent_preview>正在回复。</agent_preview>" + action).getContent());
    }

    @Test
    void neverDispatchesAnAmbiguousReadOrSearch() {
        String read = "{\"messageType\":\"read_current_draft\"}";
        String search = """
                {"messageType":"tool_call","toolCall":{"name":"web_search","instruction":"topic"}}
                """;
        String envelope = "<agent_final>%s</agent_final>";
        assertEquals("web_search", parser.parseConversation(envelope.formatted(search)).getToolCall().name());
        for (String raw : new String[]{
                envelope.formatted(read) + envelope.formatted(search),
                envelope.formatted(search) + envelope.formatted(read),
                envelope.formatted(search + read),
                envelope.formatted("```json\n" + read + "\n``` more"),
                envelope.formatted("{\"messageType\":\"text\",\"messageType\":\"read_current_draft\"}"),
                envelope.formatted("{\"messageType\":\"read_current_draft\",\"toolCall\":{\"name\":\"web_search\"}}")
        }) {
            var reply = parser.parseConversation(raw);
            assertEquals(AgentMessageTypeConstants.TEXT, reply.getMessageType(), raw);
            assertNull(reply.getToolCall());
            assertFalse(reply.getContent().contains("agent_final"));
            assertFalse(reply.getContent().contains("web_search"));
        }
    }

    @Test
    void acceptsOnlyACompleteStandaloneDeepSeekEditorRequestInConversation() {
        String call = """
                <｜｜DSML｜｜ calls>
                <｜｜DSML｜｜ invoke name="open_draft_editor">

                </｜｜DSML｜｜ invoke>
                </｜｜DSML｜｜ calls>
                """;

        var editor = parser.parseConversation(call);
        assertEquals(AgentMessageTypeConstants.TOOL_CALL, editor.getMessageType());
        assertEquals("open_draft_editor", editor.getToolCall().name());
        assertEquals("在画布中打开文章", editor.getContent());
        assertNull(parser.parseStructuredChat(call).getToolCall());
        assertNull(parser.parseConversation("例如\n" + call).getToolCall());
        assertNull(parser.parseConversation(call.replace("</｜｜DSML｜｜ calls>", "")).getToolCall());
        assertFalse(parser.parseConversation(call.replace("open_draft_editor", "delete_article_draft")).getContent().contains("DSML"));
        assertNull(parser.parseConversation(call.replace("</｜｜DSML｜｜ invoke>", "42</｜｜DSML｜｜ invoke>")).getToolCall());
    }

    @Test
    void acceptsProjectProposalsOnlyWhenEnabled() {
        String raw = """
                <agent_preview>请选择资料。</agent_preview>
                <agent_final>{"messageType":"project_candidate","content":"请选择资料。",
                  "payload":{"draftId":999,"baseVersionNo":99}}</agent_final>
                """;

        var editing = parser.parseConversation(raw);
        assertEquals(AgentMessageTypeConstants.PROJECT_CANDIDATE, editing.getMessageType());
        assertEquals("请选择资料。", editing.getContent());
        assertNull(editing.getPayload());
        assertEquals(AgentMessageTypeConstants.TEXT, parser.parseStructuredChat(raw).getMessageType());
    }

    @Test
    void parseStructuredChatShouldNormalizeInteractiveFormPayload() {
        AgentAssistantMessage message = parser.parseStructuredChat("""
                {
                  "messageType": "interactive_form",
                  "content": "请补充信息",
                  "payload": {
                    "title": "补充资料",
                    "questions": [
                      {
                        "label": "目标读者",
                        "type": "single_choice",
                        "options": [
                          {
                            "value": "Java 开发者"
                          }
                        ]
                      }
                    ]
                  }
                }
                """);

        assertEquals(AgentMessageTypeConstants.INTERACTIVE_FORM, message.getMessageType());
        assertEquals("请补充信息", message.getContent());
        assertNotNull(message.getPayload());
        assertEquals("batch", message.getPayload().getSubmitMode());
        assertTrue(message.getPayload().getFormId().startsWith("form_"));
        assertEquals(1, message.getPayload().getQuestions().size());
        assertEquals("question_1", message.getPayload().getQuestions().get(0).getId());
        assertEquals("Java 开发者", message.getPayload().getQuestions().get(0).getOptions().get(0).getLabel());
        assertEquals("Java 开发者", message.getPayload().getQuestions().get(0).getOptions().get(0).getValue());
    }

    @Test
    void parseJsonObjectShouldFailWhenPayloadIsInvalid() {
        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> parser.parseJsonObject("{invalid-json}", ArticleDraftResult.class));

        assertTrue(exception.getMessage().contains("ArticleDraftResult"));
    }
}
