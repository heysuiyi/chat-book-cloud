package com.putl.agentservice.client.engine.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.dispatch.InMemoryProviderPermits;
import com.putl.agentservice.client.engine.dispatch.ModelCallScheduler;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.RequestBudget;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.anthropic.client.AnthropicClient;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.MessagesProviderConfiguration;
import com.putl.agentservice.config.ModelDispatchProperties;
import com.putl.agentservice.configuration.channel.ManagedModelDirectory;
import com.putl.agentservice.harness.ChatAgent;
import online.putl.harness.ConversationStore;
import com.putl.agentservice.operations.ModelUsageMetrics;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.sun.net.httpserver.HttpServer;
import online.putl.harness.runtime.tool.Tool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 真实请求编码、SDK、流式解码和调度。所有请求只发往本进程的测试端点。 */
class NativeModelTest {
    private static final String TOOL = "save_writing_plan";
    private static final String ARGS = "{\"markdown\":\"# 计划\\n私有正文\"}";
    private static final String TEXT_ACTION = "<agent_final>{\"messageType\":\"tool_call\",\"toolCall\":"
            + "{\"name\":\"save_writing_plan\",\"markdown\":\"# 计划\\n私有正文\"}}</agent_final>";
    private final ObjectMapper json = new ObjectMapper();
    private final AgentModelProperties properties = new AgentModelProperties();
    private final ModelRequestFactory factory = new ModelRequestFactory(properties);
    private final ModelResponseParser parser = new ModelResponseParser();
    private final PromptTemplateLoader prompts = new PromptTemplateLoader();
    private final DiscussionChatTask chat = new DiscussionChatTask(factory, parser, prompts, new AgentMessageAssembler());
    private final ManagedModelDirectory directory = mock(ManagedModelDirectory.class);
    private final ModelUsageMetrics metrics = mock(ModelUsageMetrics.class);
    private final List<JsonNode> sent = new CopyOnWriteArrayList<>();
    private final List<String> chunks = new CopyOnWriteArrayList<>();
    private final AgentModelProperties.Provider settings = new AgentModelProperties.Provider();
    private ModelTaskExecutor engine;
    private ModelCallScheduler scheduler;
    private HttpServer server;
    private AnthropicClient messages;
    private volatile String reply;
    private volatile String followUp;
    private volatile String rejection;
    private volatile int firstStatus;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var body = json.readTree(exchange.getRequestBody());
            sent.add(body);
            boolean stream = body.path("stream").asBoolean() || exchange.getRequestURI().getPath().contains(":streamGenerateContent");
            int status = sent.size() == 1 && firstStatus > 0 ? firstStatus : 200;
            String success = sent.size() == 2 && followUp != null ? followUp : reply;
            byte[] data = (status == 200 ? success : rejection).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", stream && status == 200 ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(status, data.length);
            try (var out = exchange.getResponseBody()) { out.write(data); }
        });
        server.start();
        settings.setApiKey("test-only");
        settings.setChannelId(42L);
        settings.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        var limits = new ModelDispatchProperties();
        scheduler = new ModelCallScheduler(limits, new InMemoryProviderPermits(limits));
    }

    @AfterEach
    void stop() {
        scheduler.close();
        if (messages != null) messages.close();
        server.stop(0);
    }

    private void route(String adapter) {
        var sdk = new MessagesProviderConfiguration();
        ModelProvider provider = switch (adapter) {
            case "openai" -> new OpenAiModelProvider(properties, json);
            case "deepseek" -> new DeepSeekModelProvider(properties, json);
            case "gemini" -> new GeminiModelProvider(properties, json);
            case "anthropic" -> sdk.anthropicProvider(messages = sdk.anthropicClient(properties), properties);
            case "minimax" -> sdk.miniMaxProvider(messages = sdk.miniMaxClient(properties), properties);
            default -> throw new AssertionError(adapter);
        };
        var target = new ModelTarget(adapter, "public-alias");
        when(directory.targets(any(), any())).thenReturn(List.of(target));
        when(directory.resolveTarget(target)).thenReturn(new ManagedModelDirectory.ResolvedModel(adapter, "same-upstream",
                new ModelCatalogService.Model("public-alias", "writer", List.of(), null, 8000, 32000), settings, 42));
        engine = new ModelTaskExecutor(new ModelProviderRegistry(List.of(provider)), directory, scheduler, metrics);
    }

    private DiscussionChatTask.Input question() {
        var tool = WritingTool.SAVE_WRITING_PLAN;
        var view = new DiscussionChatTask.View("本轮权限", List.of("本轮数据"),
                List.of(new Tool.Spec(tool.id(), tool.description(), Map.of())), null);
        return new DiscussionChatTask.Input(List.of(), null, null, view);
    }

    private String quote(String text) throws Exception { return json.writeValueAsString(text); }

    private String result(String adapter, String name, String args) throws Exception {
        return switch (adapter) {
            case "openai" -> """
                    {"status":"completed","output":[{"type":"function_call","id":"fc1","call_id":"c1","name":"%s","arguments":%s,"status":"completed"}],"usage":{"input_tokens":8,"output_tokens":3}}
                    """.formatted(name, quote(args)).strip();
            case "deepseek" -> """
                    {"choices":[{"message":{"tool_calls":[{"id":"c1","type":"function","function":{"name":"%s","arguments":%s}}]},"finish_reason":"tool_calls"}],"usage":{"prompt_tokens":8,"completion_tokens":3}}
                    """.formatted(name, quote(args)).strip();
            case "gemini" -> """
                    {"candidates":[{"content":{"parts":[{"functionCall":{"name":"%s","args":%s}}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":8,"candidatesTokenCount":3}}
                    """.formatted(name, args).strip();
            default -> """
                    {"type":"message","id":"m1","role":"assistant","model":"same-upstream","content":[{"type":"tool_use","id":"c1","name":"%s","input":%s}],"stop_reason":"tool_use","stop_sequence":null,"usage":{"input_tokens":8,"output_tokens":3}}
                    """.formatted(name, args).strip();
        };
    }

    private String stream(String adapter, String name, String args) throws Exception {
        var a = quote(args.substring(0, args.length() / 2));
        var b = quote(args.substring(args.length() / 2));
        return switch (adapter) {
            case "openai" -> """
                    data: {"type":"response.output_item.added","output_index":0,"item":{"type":"function_call","name":"%s","id":"fc1"}}

                    data: {"type":"response.function_call_arguments.delta","output_index":0,"item_id":"fc1","delta":%s}

                    data: {"type":"response.function_call_arguments.delta","output_index":0,"item_id":"fc1","delta":%s}

                    data: {"type":"response.function_call_arguments.done","output_index":0,"item_id":"fc1","arguments":%s}

                    data: {"type":"response.completed","response":%s}

                    """.formatted(name, a, b, quote(args), result(adapter, name, args));
            case "deepseek" -> """
                    data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"%s","arguments":%s}}]}}]}

                    data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":%s}}]},"finish_reason":"tool_calls"}]}

                    data: {"choices":[],"usage":{"prompt_tokens":8,"completion_tokens":3}}

                    data: [DONE]

                    """.formatted(name, a, b);
            case "gemini" -> "data: " + result(adapter, name, args) + "\n\n";
            default -> """
                    event: message_start
                    data: {"type":"message_start","message":{"id":"m1","type":"message","role":"assistant","model":"same-upstream","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":8,"output_tokens":0}}}

                    event: content_block_start
                    data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"c1","name":"%s","input":{}}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":%s}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":%s}}

                    event: content_block_stop
                    data: {"type":"content_block_stop","index":0}

                    event: message_delta
                    data: {"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":3}}

                    event: message_stop
                    data: {"type":"message_stop"}

                    """.formatted(name, a, b);
        };
    }

    @ParameterizedTest
    @ValueSource(strings = {"openai", "deepseek", "anthropic", "minimax", "gemini"})
    void nativeCallsWithNoTextHaveIdenticalArgumentsAndUsage(String adapter) throws Exception {
        route(adapter);
        reply = stream(adapter, TOOL, ARGS);
        var streamed = engine.execute(chat, question(), chunks::add, StreamingControl.noop());
        assertThat(chunks).isEmpty();
        assertThat(streamed.getTokenInput()).isEqualTo(8);
        assertThat(streamed.getTokenOutput()).isEqualTo(3);
        assertThat(streamed.getData().getMessageType()).isEqualTo("tool_call");
        assertThat(streamed.getData().getToolCall().markdown()).isEqualTo("# 计划\n私有正文");
        verify(metrics).record(eq(adapter), eq("public-alias"), eq(42L), any());
        reply = result(adapter, TOOL, ARGS);
        var sync = engine.execute(chat, question());
        assertThat(sync.getData()).isEqualTo(streamed.getData());
        assertThat(sent).hasSize(2);
        String schema = switch (adapter) {
            case "openai" -> "/tools/0/parameters";
            case "deepseek" -> "/tools/0/function/parameters";
            case "gemini" -> "/tools/0/functionDeclarations/0/parametersJsonSchema";
            default -> "/tools/0/input_schema";
        };
        for (var request : sent) {
            assertThat(request.at(schema + "/required/0").asText()).isEqualTo("markdown");
            assertThat(request.toString()).contains("本轮权限", "本轮数据").doesNotContain("<tools>", "toolCall.name", "delete_article_draft");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"openai", "deepseek", "anthropic", "minimax", "gemini"})
    void anIncompleteToolNeverReachesBusinessCode(String adapter) throws Exception {
        route(adapter);
        String full = stream(adapter, TOOL, ARGS);
        reply = switch (adapter) {
            case "openai" -> full.substring(0, full.indexOf("data: {\"type\":\"response.completed\""));
            case "deepseek" -> full.substring(0, full.indexOf("data: [DONE]"));
            case "gemini" -> full.replace("STOP", "MAX_TOKENS");
            default -> full.substring(0, full.indexOf("event: message_stop"));
        };
        assertThatThrownBy(() -> engine.execute(chat, question(), chunks::add, StreamingControl.noop()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(sent).hasSize(1);
        assertThat(chunks).isEmpty();
    }

    @Test
    void rejectsUnlistedDuplicateOrInvalidCallsAndCannotRunToolsFromNativeText() throws Exception {
        route("openai");
        for (String args : List.of("{}", "{\"markdown\":2}", "{\"markdown\":\"a\",\"markdown\":\"b\"}",
                "{\"markdown\":\"a\",\"name\":\"delete_article_draft\"}", ARGS + ARGS)) {
            reply = result("openai", TOOL, args);
            assertThatThrownBy(() -> engine.execute(chat, question())).isInstanceOf(IllegalStateException.class);
        }
        reply = result("openai", "publish_article_draft", "{}");
        assertThatThrownBy(() -> engine.execute(chat, question())).isInstanceOf(IllegalStateException.class);
        com.fasterxml.jackson.databind.node.ArrayNode duplicate = json.readTree(result("openai", TOOL, ARGS)).withArray("output");
        duplicate.add(duplicate.get(0));
        reply = "{\"output\":" + duplicate + "}";
        assertThatThrownBy(() -> engine.execute(chat, question())).isInstanceOf(IllegalStateException.class);
        reply = "{\"output\":[{\"content\":[{\"type\":\"output_text\",\"text\":" + quote(TEXT_ACTION) + "}]}]}";
        assertThat(engine.execute(chat, question()).getData().getToolCall()).isNull();
        assertThat(sent).hasSize(8);
    }

    private String textStream(String adapter, String text) throws Exception {
        var body = quote(text);
        return switch (adapter) {
            case "openai" -> """
                    data: {"type":"response.output_text.delta","delta":%s}

                    data: {"type":"response.completed","response":{"status":"completed","output":[{"content":[{"type":"output_text","text":%s}]}]}}

                    """.formatted(body, body);
            case "deepseek" -> """
                    data: {"choices":[{"delta":{"content":%s},"finish_reason":"stop"}]}

                    data: [DONE]

                    """.formatted(body);
            case "gemini" -> """
                    data: {"candidates":[{"content":{"parts":[{"text":%s}]},"finishReason":"STOP"}]}

                    """.formatted(body);
            default -> """
                    event: content_block_delta
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":%s}}

                    event: message_delta
                    data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":4}}

                    event: message_stop
                    data: {"type":"message_stop"}

                    """.formatted(body);
        };
    }

    @ParameterizedTest
    @ValueSource(strings = {"openai", "deepseek", "anthropic", "minimax", "gemini"})
    void ordinaryChatStreamsOneCopyEvenWhenToolsAreAvailable(String adapter) throws Exception {
        route(adapter);
        var text = "雨停了，街灯亮了".repeat(16);
        reply = textStream(adapter, text);
        var answer = engine.execute(chat, question(), chunks::add, StreamingControl.noop());
        assertThat(answer.getData().getContent()).isEqualTo(text);
        assertThat(answer.getData().getToolCall()).isNull();
        assertThat(String.join("", chunks)).isEqualTo(text);
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).toString()).doesNotContain("agent_preview");
    }

    @ParameterizedTest
    @ValueSource(strings = {"openai", "deepseek", "anthropic", "minimax", "gemini"})
    void inconsistentCallOrStopSignalsCannotAuthorizeAnAction(String adapter) throws Exception {
        route(adapter);
        var full = stream(adapter, TOOL, ARGS);
        reply = switch (adapter) {
            case "openai" -> full.replaceFirst(TOOL, "other_tool");
            case "deepseek" -> full.replace("\"finish_reason\":\"tool_calls\"", "\"finish_reason\":\"stop\"");
            case "gemini" -> full.replace("STOP", "MAX_TOKENS") + "data: {\"candidates\":[{\"finishReason\":\"STOP\"}]}\n\n";
            default -> full.replace("event: message_delta", """
                    event: message_delta
                    data: {"type":"message_delta","delta":{"stop_reason":"max_tokens"},"usage":{"output_tokens":3}}

                    event: message_delta""");
        };
        assertThatThrownBy(() -> engine.execute(chat, question(), chunks::add, StreamingControl.noop()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(sent).hasSize(1);
        assertThat(chunks).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"openai", "deepseek", "anthropic", "minimax", "gemini"})
    void onlyExplicitRejectionBeforeOutputAllowsOneCompatibilityAttempt(String adapter) throws Exception {
        route(adapter);
        firstStatus = 400;
        rejection = """
                {"type":"error","error":{"type":"invalid_request_error","message":"The tools field is not supported"}}
                """;
        reply = textStream(adapter, TEXT_ACTION);
        var answer = engine.execute(chat, question(), chunks::add, StreamingControl.noop());
        assertThat(answer.getData().getToolCall().name()).isEqualTo(TOOL);
        assertThat(chunks).isEmpty();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0).has("tools")).isTrue();
        assertThat(sent.get(1).has("tools")).isFalse();
        assertThat(sent.get(1).toString()).contains("<tools>", TOOL, "本轮权限", "required", "markdown");
        verify(metrics).record(eq(adapter), eq("public-alias"), eq(42L), any());
        engine.execute(chat, question(), chunks::add, StreamingControl.noop());
        assertThat(sent.get(2).has("tools")).isFalse();
        settings.setConnectionVersion(2L);
        reply = stream(adapter, TOOL, ARGS);
        engine.execute(chat, question(), chunks::add, StreamingControl.noop());
        assertThat(sent).hasSize(4);
        assertThat(sent.get(3).has("tools")).isTrue();
        assertThat(chunks).isEmpty();
    }

    @Test
    void readThenProposeUsesTheSameWorkspaceAndApprovesExactlyOnce() throws Exception {
        route("openai");
        reply = stream("openai", "read_current_draft", "{}");
        followUp = stream("openai", "precise_edit_draft", "{\"originalText\":\"下雨了。\",\"replacement\":\"雨停了。\"}");
        var draft = DraftDetailDTO.builder().draftId(21).articleId(9).currentVersionNo(4)
                .content("下雨了。").status("DRAFT").build();
        var reads = new AtomicInteger();
        var proposals = new AtomicInteger();
        var actions = new ChatAgent.Actions(() -> 21, () -> {
            reads.incrementAndGet();
            return draft;
        }, new WritingResources(true, WritingResources.DraftState.UNAVAILABLE, false),
                "将第一句替换为雨停了。", (call, version) -> {
                    assertThat(call.replacement()).isEqualTo("雨停了。");
                    assertThat(version).isEqualTo(new WritingResources.DraftVersion(21, 4));
                    proposals.incrementAndGet();
                    return new DraftProposal("approval-id", call.name(), "精确修改", 1, null);
                });
        var agent = new ChatAgent(engine, chat, mock(WebSearch.class));
        var turn = agent.respond(new ChatAgent.Request(ConversationStore.memory(), "写作对话", null, null, null, "manual", null), actions, () -> chunks::add, StreamingControl.noop());
        assertThat(reads.get()).isOne();
        assertThat(proposals.get()).isOne();
        assertThat(turn.proposal().approvalId()).isEqualTo("approval-id");
        assertThat(turn.reply().getTokenOutput()).isEqualTo(6);
        assertThat(chunks).isEmpty();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0).path("tools").toString()).contains("read_current_draft").doesNotContain("precise_edit_draft");
        assertThat(sent.get(1).path("tools").toString()).contains("precise_edit_draft").doesNotContain("read_current_draft");
        assertThat(sent.get(1).path("instructions").asText()).doesNotContain("下雨了。");
        assertThat(sent.get(1).path("input").toString()).contains("下雨了。");
    }

    @Test
    void cancellingAfterTextDiscardsTheFollowingActionWithoutRetrying() throws Exception {
        route("openai");
        reply = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"我来整理\"}\n\n" + stream("openai", TOOL, ARGS);
        var control = new AgentRunControl("owner", 1, "stop");
        assertThatThrownBy(() -> engine.execute(chat, question(), chunk -> {
            chunks.add(chunk);
            control.cancel("stop");
        }, control)).isInstanceOf(StreamingCancelledException.class);
        assertThat(chunks).containsExactly("我来整理");
        assertThat(sent).hasSize(1);
    }

    @Test
    void schemaRejectionDowngradesOnlyTheAffectedCapability() throws Exception {
        route("openai");
        firstStatus = 422;
        rejection = "{\"error\":{\"message\":\"unsupported parameter text.format\"}}";
        reply = "{\"output\":[{\"content\":[{\"type\":\"output_text\",\"text\":" + quote("{\"summary\":\"摘要正文\"}") + "}]}]}";
        var task = new ArticleSummaryTask(factory, parser, prompts);
        var result = engine.execute(task, new ArticleSummaryTask.Input("标题", "内容"));
        assertThat(result.getData().getSummary()).isEqualTo("摘要正文");
        assertThat(sent.get(0).has("text")).isTrue();
        assertThat(sent.get(1).has("text")).isFalse();
        reply = result("openai", TOOL, ARGS);
        assertThat(engine.execute(chat, question()).getData().getToolCall().name()).isEqualTo(TOOL);
        assertThat(sent.get(2).has("tools")).isTrue();
    }

    @Test
    void invalidNativeSchemaResultIsNotTreatedAsCapabilityRejection() throws Exception {
        route("openai");
        reply = "{\"output\":[{\"content\":[{\"type\":\"output_text\",\"text\":" + quote("{\"summary\":42}") + "}]}]}";
        var task = new ArticleSummaryTask(factory, parser, prompts);
        assertThatThrownBy(() -> engine.execute(task, new ArticleSummaryTask.Input("标题", "内容")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(sent).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 429, 500})
    void unrelatedErrorsNeverTriggerReplay(int status) {
        route("openai");
        firstStatus = status;
        rejection = "{\"error\":{\"message\":\"Invalid credentials\"}}";
        assertThatThrownBy(() -> engine.execute(chat, question())).isInstanceOf(IllegalStateException.class);
        assertThat(sent).hasSize(1);
    }

    @Test
    void budgetIsRecheckedBeforeSendingTheLongerTextFallback() {
        route("openai");
        var prepared = chat.prepare(question()).withModel("same-upstream", null, null, 8000);
        int window = Math.toIntExact(RequestBudget.estimate(prepared)) + 8000;
        var metadata = new ModelCatalogService.Model("public-alias", "writer", List.of(), null, 8000, window);
        var budget = RequestBudget.forModel(metadata, 8000);
        assertThat(budget.fits(prepared.withNativeFormat())).isTrue();
        assertThat(budget.fits(prepared)).isFalse();
        when(directory.resolveTarget(new ModelTarget("openai", "public-alias"))).thenReturn(
                new ManagedModelDirectory.ResolvedModel("openai", "same-upstream", metadata, settings, 42));
        firstStatus = 400;
        rejection = "{\"error\":{\"message\":\"Tools are not supported\"}}";
        assertThatThrownBy(() -> engine.execute(chat, question()))
                .isInstanceOfSatisfying(ModelDispatchException.class, error ->
                        assertThat(error.code()).isEqualTo(ModelDispatchException.Code.MODEL_CONTEXT_LIMIT));
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).has("tools")).isTrue();
    }

    @Test
    void rejectingAnOptionalSummaryKeepsToolsAndDoesNotProbeAgain() throws Exception {
        route("openai");
        var control = new AgentRunControl("user", 1, "request");
        control.observeReasoningSummary((id, delta) -> {});
        firstStatus = 400;
        rejection = "{\"error\":{\"param\":\"reasoning\",\"message\":\"Unsupported parameter\"}}";
        reply = textStream("openai", "正文");
        engine.execute(chat, question(), chunks::add, control);
        engine.execute(chat, question(), chunks::add, control);
        assertThat(chunks).containsExactly("正文", "正文");
        assertThat(sent).hasSize(3).allMatch(request -> request.has("tools"));
        assertThat(sent.get(0).at("/reasoning/summary").asText()).isEqualTo("auto");
        assertThat(sent.get(1).has("reasoning")).isFalse();
        assertThat(sent.get(2).has("reasoning")).isFalse();
    }

    @Test
    void permissionErrorsCannotTriggerAnOptionRetry() {
        route("openai");
        var control = new AgentRunControl("user", 1, "request");
        control.observeReasoningSummary((id, delta) -> {});
        firstStatus = 403;
        rejection = "{\"error\":{\"message\":\"Unsupported reasoning.summary for this account\"}}";
        assertThatThrownBy(() -> engine.execute(chat, question(), chunks::add, control)).isInstanceOf(IllegalStateException.class);
        assertThat(sent).hasSize(1);
    }

    @Test
    void sameIdentifierOnOtherChannelsKeepsIndependentCapabilities() throws Exception {
        route("openai");
        settings.setCapabilities(List.of(new AgentModelProperties.Capability(42, "same-upstream", false, false)));
        reply = "{\"output\":[{\"content\":[{\"type\":\"output_text\",\"text\":" + quote(TEXT_ACTION) + "}]}]}";
        assertThat(engine.execute(chat, question()).getData().getToolCall().name()).isEqualTo(TOOL);
        settings.setChannelId(43L);
        reply = result("openai", TOOL, ARGS);
        assertThat(engine.execute(chat, question()).getData().getToolCall().name()).isEqualTo(TOOL);
        assertThat(sent.get(0).has("tools")).isFalse();
        assertThat(sent.get(1).has("tools")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"openai", "deepseek", "anthropic", "minimax", "gemini"})
    void structuredResultsUseSchemaOnlyWhenSupported(String adapter) throws Exception {
        route(adapter);
        var body = quote("{\"summary\":\"摘要正文\"}");
        reply = switch (adapter) {
            case "openai" -> "{\"output\":[{\"content\":[{\"type\":\"output_text\",\"text\":" + body + "}]}]}";
            case "deepseek" -> "{\"choices\":[{\"message\":{\"content\":" + body + "}}]}";
            case "gemini" -> "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":" + body + "}]},\"finishReason\":\"STOP\"}]}";
            default -> """
                    {"id":"m","type":"message","role":"assistant","model":"same-upstream","stop_reason":"end_turn",
                     "content":[{"type":"text","text":%s}],"usage":{"input_tokens":8,"output_tokens":3}}
                    """.formatted(body);
        };
        var task = new ArticleSummaryTask(factory, parser, prompts);
        var answer = engine.execute(task, new ArticleSummaryTask.Input("标题", "正文"));
        assertThat(answer.getData().getSummary()).isEqualTo("摘要正文");
        var request = sent.get(0);
        String path = switch (adapter) {
            case "openai" -> "/text/format/schema";
            case "gemini" -> "/generationConfig/responseJsonSchema";
            default -> "/output_config/format/schema";
        };
        if (adapter.equals("deepseek") || adapter.equals("minimax")) {
            assertThat(request.toString()).doesNotContain("json_schema", "responseJsonSchema");
        } else {
            assertThat(request.at(path + "/properties/summary/type").asText()).isEqualTo("string");
        }
        assertThat(request.has("tools")).isFalse();
    }
}
