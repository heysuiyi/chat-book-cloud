package com.putl.agentservice.client.engine.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.dispatch.InMemoryProviderPermits;
import com.putl.agentservice.client.engine.dispatch.ModelCallScheduler;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.response.ModelStream;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.MessagesProviderConfiguration;
import com.putl.agentservice.config.ModelDispatchProperties;
import com.putl.agentservice.configuration.channel.ManagedModelDirectory;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.operations.ModelUsageMetrics;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelProviderContractTest {
    private record Input(AgentModelSelection selection) implements ModelTask.Options {}

    private final ObjectMapper json = new ObjectMapper();
    private final List<ObservedRequest> seen = new CopyOnWriteArrayList<>();
    private final AgentModelProperties properties = new AgentModelProperties();
    private HttpServer server;
    private String base;
    private volatile String streamOverride;

    @BeforeEach
    void startLocalProviderFixtures() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        for (String id : List.of("openai", "deepseek", "anthropic", "minimax", "gemini")) {
            var settings = properties.settings(id);
            settings.setBaseUrl(base + "/" + id);
            settings.setApiKey("fixture-credential-" + id);
        }
    }

    @AfterEach
    void stopFixtures() {
        server.stop(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"deepseek", "gemini", "openai"})
    void exposesPaymentFailureWithoutUpstreamDetailsForVerificationAndChat(String id) {
        server.createContext("/unfunded", exchange -> {
            byte[] body = "private-upstream-details".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(402, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        var settings = properties.settings(id);
        settings.setBaseUrl(base + "/unfunded");
        var provider = httpProvider(id);
        var request = ModelRequest.builder().model("fixture-model").maxOutputTokens(64).addUserMessage("write").build();
        var verification = assertThrows(ModelDispatchException.class, () -> provider.verify(request, settings));
        var chat = assertThrows(ModelDispatchException.class,
                () -> provider.executeStream(request, ignored -> {}, StreamingControl.noop(), settings));
        for (var error : List.of(verification, chat)) {
            assertEquals(ModelDispatchException.Code.MODEL_PAYMENT_REQUIRED, error.code());
            assertTrue(error.getMessage().contains("额度"));
            assertFalse(error.getMessage().contains("private-upstream-details"));
        }
    }

    private ModelProvider httpProvider(String id) {
        return switch (id) {
            case "deepseek" -> new DeepSeekModelProvider(properties, json);
            case "gemini" -> new GeminiModelProvider(properties, json);
            case "openai" -> new OpenAiModelProvider(properties, json);
            default -> throw new AssertionError(id);
        };
    }

    @ParameterizedTest
    @ValueSource(strings = {"deepseek", "gemini", "openai"})
    void cancellationStopsStreamingAndPreventsNewRequests(String id) {
        var provider = httpProvider(id);
        var request = ModelRequest.builder().model("gemini-4-carbon").maxOutputTokens(64).addUserMessage("write").build();
        var control = new AgentRunControl("user", 1, "cancel");
        var chunks = new ArrayList<String>();
        assertThrows(StreamingCancelledException.class, () -> provider.executeStream(request, chunk -> {
            chunks.add(chunk);
            control.cancel("stop");
        }, control));
        assertEquals(List.of("visible"), chunks);
        assertThrows(StreamingCancelledException.class, () -> provider.executeStream(request, chunks::add, control));
        assertEquals(1, seen.size());
    }

    @Test
    void registersConcreteVendorAdaptersInSpring() {
        new ApplicationContextRunner()
                .withUserConfiguration(MessagesProviderConfiguration.class, ModelProviderRegistry.class,
                        OpenAiModelProvider.class, DeepSeekModelProvider.class, GeminiModelProvider.class)
                .withBean(ObjectMapper.class, () -> new ObjectMapper())
                .run(context -> {
                    assertEquals(5, context.getBeansOfType(ModelProvider.class).size());
                    ModelProviderRegistry factory = context.getBean(ModelProviderRegistry.class);
                    assertInstanceOf(MiniMaxModelProvider.class, factory.resolve("minimax"));
                    assertInstanceOf(DeepSeekModelProvider.class, factory.resolve("deepseek"));
                    assertInstanceOf(OpenAiModelProvider.class, factory.resolve("openai"));
                    assertInstanceOf(AnthropicModelProvider.class, factory.resolve("anthropic"));
                    assertInstanceOf(GeminiModelProvider.class, factory.resolve("gemini"));
                });
    }

    @Test
    void geminiUsesChannelSnapshotAndReturnsOnlyVisibleText() {
        var provider = new GeminiModelProvider(properties, json);
        var snapshot = new AgentModelProperties.Provider(base + "/gemini/v1beta/", null);
        snapshot.setApiKey("channel+key");
        var request = ModelRequest.builder().model("models/gemini-4-carbon").systemPrompt("system notes")
                .addUserMessage("Question").addAssistantMessage("Previous answer").addUserMessage("Follow up")
                .maxOutputTokens(150).temperature(0.4).build();
        var result = provider.execute(request, snapshot);
        assertEquals("visible text", result.getData());
        assertEquals(2, result.getTokenInput());
        assertEquals(3, result.getTokenOutput());
        assertEquals(1L, result.getCacheUsage().readTokens());
        assertEquals("/gemini/v1beta/models/gemini-4-carbon:generateContent?key=channel%2Bkey", seen.get(0).path());
        JsonNode body = seen.get(0).body();
        assertEquals("system notes", body.at("/systemInstruction/parts/0/text").asText());
        assertEquals("model", body.at("/contents/1/role").asText());
        assertEquals(150, body.at("/generationConfig/maxOutputTokens").asInt());
        assertEquals(0.4, body.at("/generationConfig/temperature").asDouble());

        List<String> chunks = new ArrayList<>();
        var streamed = provider.executeStream(request, chunks::add, StreamingControl.noop(), snapshot);
        assertEquals(List.of("visible", " text"), chunks);
        assertEquals("visible text", streamed.getData());
        assertEquals(3, streamed.getTokenOutput());
        assertEquals(1L, streamed.getCacheUsage().readTokens());
        assertEquals("/gemini/v1beta/models/gemini-4-carbon:streamGenerateContent?key=channel%2Bkey&alt=sse", seen.get(1).path());
    }

    @Test
    void discoversGeminiGenerationModelsAcrossPages() {
        var catalog = new ModelCatalogService(json).discoverForAdmin("gemini", properties.settings("gemini"));
        assertEquals(List.of("gemini-4-carbon", "gemini-other"), catalog.models().stream()
                .map(ModelCatalogService.Model::id).toList());
        assertEquals(8192, catalog.models().get(0).maxOutputTokens());
        assertEquals(1_048_576, catalog.models().get(0).contextWindowTokens());
        assertEquals(262_144, catalog.models().get(1).contextWindowTokens());
        assertEquals("Gemini Carbon", catalog.models().get(0).label());
        assertEquals("/gemini/v1beta/models?key=fixture-credential-gemini&pageToken=next%2Bpage", seen.get(1).path());
    }

    @Test
    void allProvidersUseTheirOwnCredentialsAndThinkingFormat() {
        MessagesProviderConfiguration sdk = new MessagesProviderConfiguration();
        var anthropic = sdk.anthropicClient(properties);
        var minimax = sdk.miniMaxClient(properties);
        var limits = new ModelDispatchProperties();
        try (var scheduler = new ModelCallScheduler(limits, new InMemoryProviderPermits(limits))) {
            var factory = new ModelProviderRegistry(List.of(
                    sdk.anthropicProvider(anthropic, properties), sdk.miniMaxProvider(minimax, properties),
                    new OpenAiModelProvider(properties, json), new DeepSeekModelProvider(properties, json)));
            var directory = org.mockito.Mockito.mock(ManagedModelDirectory.class);
            var catalog = new ModelCatalogService(json);
            org.mockito.Mockito.when(directory.targets(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("fixture")))
                    .thenAnswer(invocation -> {
                        AgentModelSelection selection = invocation.getArgument(0);
                        return List.of(new ModelTarget(selection.providerId(), selection.modelId()));
                    });
            org.mockito.Mockito.when(directory.resolveTarget(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
                ModelTarget target = invocation.getArgument(0);
                return new ManagedModelDirectory.ResolvedModel(target.providerId(), target.modelId(),
                        catalog.describeModel(target.providerId(), target.modelId()), properties.settings(target.providerId()), 12L);
            });
            var engine = new ModelTaskExecutor(factory, directory, scheduler, org.mockito.Mockito.mock(ModelUsageMetrics.class));

            assertEquals("visible", invoke(engine, "openai", "gpt-5.4", "high").getData());
            assertEquals("visible", invoke(engine, "deepseek", "deepseek-flash", "max").getData());
            assertEquals("visible", invoke(engine, "anthropic", "claude-sonnet-4-6", "high").getData());
            assertEquals("visible", invoke(engine, "minimax", "MiniMax-M3.1-Flash", "medium").getData());

            assertEquals(4, seen.size());
            assertEquals("Bearer fixture-credential-openai", seen.get(0).auth());
            assertEquals("Bearer fixture-credential-deepseek", seen.get(1).auth());
            assertEquals("fixture-credential-anthropic", seen.get(2).auth());
            assertEquals("fixture-credential-minimax", seen.get(3).auth());
            assertEquals("high", seen.get(0).body().path("reasoning").path("effort").asText());
            assertEquals("max", seen.get(1).body().path("reasoning_effort").asText());
            assertEquals("adaptive", seen.get(2).body().path("thinking").path("type").asText());
            assertEquals("high", seen.get(2).body().path("output_config").path("effort").asText());
            assertEquals("medium", seen.get(3).body().path("output_config").path("effort").asText());
            assertEquals("/minimax/v1/messages", seen.get(3).path());

            assertThrows(IllegalArgumentException.class, () -> invoke(engine, "minimax", "manually-entered", "max"));
            assertEquals(4, seen.size());
            assertEquals("visible", invoke(engine, "minimax", "manually-entered", null).getData());
            assertEquals("manually-entered", seen.get(4).body().path("model").asText());
        } finally {
            anthropic.close();
            minimax.close();
        }
    }

    @Test
    void discoversCapabilitiesUsingChannelCredentials() {
        var catalog = new ModelCatalogService(json);

        assertEquals(List.of("gpt-5.4"), catalog.discoverForAdmin("openai", properties.settings("openai"))
                .models().stream().map(ModelCatalogService.Model::id).toList());
        assertEquals(List.of("none", "low", "high", "max"),
                catalog.discoverForAdmin("deepseek", properties.settings("deepseek")).models().get(0).efforts());
        var claude = catalog.discoverForAdmin("anthropic", properties.settings("anthropic"));
        assertEquals("dynamic", claude.source());
        assertEquals(2, claude.models().size());
        assertEquals(List.of("none", "high"), claude.models().get(0).efforts());
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, assertThrows(ResponseStatusException.class,
                () -> catalog.discoverForAdmin("minimax", properties.settings("minimax"))).getStatusCode());
        assertTrue(catalog.describeModel("minimax", "MiniMax-M3.1-Flash").efforts().contains("medium"));
        assertFalse(seen.stream().anyMatch(call -> call.path().startsWith("/minimax")));
        assertTrue(seen.stream().anyMatch(call -> call.path().contains("after_id=claude-sonnet-4-6")));
        assertFalse(json.valueToTree(claude).toString().contains("fixture-credential"));
    }

    @Test
    void discoveryWithoutCredentialsDoesNotCallTheVendor() {
        var catalog = new ModelCatalogService(json);
        properties.settings("openai").setApiKey("");
        assertThrows(IllegalArgumentException.class, () -> catalog.discoverForAdmin("openai", properties.settings("openai")));
        assertTrue(seen.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"deepseek-flash", "deepseek-v4-pro"})
    void deepSeekStreamsReasoningAndAnswerThroughSeparateChannels(String model) {
        var executor = new DeepSeekModelProvider(properties, json);
        var events = new ArrayList<String>();
        var control = new AgentRunControl("user", 1, "request");
        control.observeReasoningState(active -> events.add(active ? "thinking" : "finished"));
        control.observeReasoningSummary((id, delta) -> events.add(delta));
        control.observeReasoningContent(delta -> events.add("reasoning: " + delta));
        var response = executor.executeStream(ModelRequest.builder().model(model).effort("high", "native")
                .maxOutputTokens(100).addUserMessage("write").build(), events::add, control);
        assertEquals("high", seen.get(0).body().path("reasoning_effort").asText());
        assertEquals(List.of("thinking", "reasoning: hidden", "reasoning: more hidden reasoning", "finished",
                "visible", " ", "text"), events);
        assertEquals("visible text", response.getData());
        assertEquals(2, response.getTokenInput());
        assertEquals(3, response.getTokenOutput());
        assertEquals(1L, response.getCacheUsage().readTokens());
    }

    @Test
    void openAiAndMessagesAdaptersStreamVisibleTextOnly() {
        MessagesProviderConfiguration sdk = new MessagesProviderConfiguration();
        var anthropic = sdk.anthropicClient(properties);
        var minimax = sdk.miniMaxClient(properties);
        try {
            for (ModelProvider provider : List.of(new OpenAiModelProvider(properties, json),
                    sdk.anthropicProvider(anthropic, properties), sdk.miniMaxProvider(minimax, properties))) {
                var chunks = new ArrayList<String>();
                var request = ModelRequest.builder().model("fixture-model").maxOutputTokens(5000)
                        .effort("high", "adaptive").addUserMessage("write").build();
                var result = provider.executeStream(request, chunks::add, StreamingControl.noop());
                assertEquals(List.of("visible", " ", "text"), chunks, provider.id());
                assertEquals("visible text", result.getData(), provider.id());
                assertEquals("openai".equals(provider.id()) ? 2 : 11, result.getTokenInput(), provider.id());
                assertEquals(3, result.getTokenOutput(), provider.id());
                assertEquals("openai".equals(provider.id()) ? 0L : 5L, result.getCacheUsage().readTokens(), provider.id());
                assertEquals("openai".equals(provider.id()) ? 1L : 4L, result.getCacheUsage().writeTokens(), provider.id());
            }
        } finally {
            anthropic.close();
            minimax.close();
        }
    }

    @Test
    void openAiRequiresACompletedResponseEvenAfterVisibleDeltas() {
        var provider = new OpenAiModelProvider(properties, json);
        String preview = """
                data: {"type":"response.output_text.delta","delta":"visible"}

                """;
        assertIncomplete(provider, preview);
        assertIncomplete(provider, preview + "data: [DONE]\n\n");
        assertIncomplete(provider, preview + """
                data: {"type":"response.incomplete","response":{"status":"incomplete"}}

                """);
        assertIncomplete(provider, preview + """
                data: {"type":"response.completed","response":{"status":"incomplete"}}

                """);
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "low", "high"})
    void localResponsesTypesOnlyAssistantHistoryAcrossTurns(String effort) throws IOException {
        var provider = new OpenAiModelProvider(properties, json);
        var local = new AgentModelProperties.Provider(base + "/llama/v1/", null);
        local.setApiKey("fixture-local");
        local.setPublicModelId("minicpm5-15b-a2.5b");
        var conversation = ModelRequest.builder().model("a2.5b").effort(effort, "native")
                .maxOutputTokens(128).addUserMessage("你好");
        var first = provider.execute(conversation.build(), local);
        var followUp = conversation.addAssistantMessage(first.getData()).addUserMessage("继续").build();
        var control = new AgentRunControl("user", 1, "request");
        control.observeReasoningSummary((id, delta) -> {});
        var second = provider.executeStream(followUp, ignored -> {}, control, local);
        assertEquals("visible text", second.getData());
        provider.execute(conversation.addAssistantMessage(second.getData()).addUserMessage("再说一句").build(), local);

        assertEquals(3, seen.size());
        assertEquals(json.readTree("""
                [{"role":"user","content":"你好"}]
                """), seen.get(0).body().path("input"));
        assertEquals(effort, seen.get(1).body().at("/reasoning/effort").asText());
        assertEquals("a2.5b", seen.get(1).body().path("model").asText());
        assertEquals("message", seen.get(1).body().at("/input/1/type").asText());
        assertEquals(json.readTree("""
                [{"role":"user","content":"你好"},
                 {"type":"message","role":"assistant","content":"visible"},
                 {"role":"user","content":"继续"},
                 {"type":"message","role":"assistant","content":"visible text"},
                 {"role":"user","content":"再说一句"}]
                """), seen.get(2).body().path("input"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"minicpm5-15b-a2.5b", "a2.5b"})
    void localResponsesStreamThinkingBeforeTheFirstAnswerDelta(String publicModelId) {
        var local = new AgentModelProperties.Provider(base + "/llama", null);
        local.setApiKey("fixture-local");
        local.setPublicModelId(publicModelId);
        var request = ModelRequest.builder().model("local-upstream").effort("high", "native")
                .maxOutputTokens(512).addUserMessage("写一份贺辞吧").build();
        streamOverride = """
                data: {"type":"response.reasoning_text.delta","delta":"片段"}

                """.repeat(64) + """
                data: {"type":"response.reasoning_text.done","text":"整段内容不应再次追加"}

                data: {"type":"response.output_text.delta","delta":"祝贺！"}

                data: {"type":"response.completed","response":{"status":"completed"}}

                """;
        var events = new ArrayList<String>();
        var control = new AgentRunControl("user", 1, "request");
        control.observeReasoningState(active -> events.add(active ? "thinking" : "finished"));
        control.observeReasoningContent(delta -> events.add("thinking:" + delta));
        control.observeReasoningSummary((id, delta) -> events.add("summary:" + delta));

        var result = new OpenAiModelProvider(properties, json).executeStream(request, events::add, control, local);

        assertEquals("thinking", events.get(0));
        assertEquals(Collections.nCopies(64, "thinking:片段"), events.subList(1, 65));
        assertEquals(List.of("finished", "祝贺！"), events.subList(65, events.size()));
        assertEquals("祝贺！", result.getData());
    }

    @Test
    void localThinkingEndsOnAnswerWithoutDoneAndIsIsolatedByPublicModel() {
        var provider = new OpenAiModelProvider(properties, json);
        var request = ModelRequest.builder().model("a2.5b").effort("low", "native")
                .maxOutputTokens(128).addUserMessage("继续").build();
        streamOverride = """
                data: {"type":"response.reasoning_text.delta","delta":""}

                data: {"type":"response.reasoning_text.delta","delta":"片段"}

                data: {"type":"response.output_text.delta","delta":"正文"}

                data: {"type":"response.completed","response":{}}

                """;
        var events = new ArrayList<String>();
        var control = new AgentRunControl("user", 1, "request");
        control.observeReasoningState(active -> events.add(active ? "thinking" : "finished"));
        control.observeReasoningContent(events::add);
        var local = new AgentModelProperties.Provider(base + "/llama", null);
        local.setApiKey("fixture-local");
        local.setPublicModelId("minicpm5-15b-a2.5b");
        provider.executeStream(request, events::add, control, local);
        assertEquals(List.of("thinking", "片段", "finished", "正文"), events);

        events.clear();
        var disabled = request.withModel(request.getModel(), "none", "native", request.getMaxOutputTokens());
        provider.executeStream(disabled, events::add, control, local);
        assertEquals(List.of("正文"), events);

        events.clear();
        var other = properties.settings("openai");
        other.setPublicModelId("other-model");
        provider.executeStream(request, events::add, control, other);
        assertEquals(List.of("正文"), events);
    }

    @Test
    void resumedLocalConversationDoesNotChangeOtherRoutesWithTheSameUpstreamId() throws IOException {
        var provider = new OpenAiModelProvider(properties, json);
        var local = new AgentModelProperties.Provider(base + "/llama", null);
        local.setApiKey("fixture-local");
        local.setPublicModelId("a2.5b");
        var request = ModelRequest.builder().model("minicpm5-15b-a2.5b").maxOutputTokens(128)
                .addUserMessage("你好").addAssistantMessage("上一条回复").addUserMessage("继续").build();
        provider.execute(request, local);
        var other = properties.settings("openai");
        other.setPublicModelId("other-model");
        provider.execute(request, other);

        assertEquals(2, seen.size());
        assertEquals("message", seen.get(0).body().at("/input/1/type").asText());
        assertEquals(json.readTree("""
                [{"role":"user","content":"你好"},
                 {"role":"assistant","content":"上一条回复"},
                 {"role":"user","content":"继续"}]
                """), seen.get(1).body().path("input"));
    }

    @Test
    void messagesRequiresMessageStopAndRejectsTokenTruncation() {
        var sdk = new MessagesProviderConfiguration();
        var client = sdk.anthropicClient(properties);
        try {
            var provider = sdk.anthropicProvider(client, properties);
            String preview = """
                    event: content_block_delta
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"visible"}}

                    """;
            assertIncomplete(provider, preview);
            assertIncomplete(provider, preview + """
                    event: message_delta
                    data: {"type":"message_delta","delta":{"stop_reason":"max_tokens"},"usage":{"output_tokens":1}}

                    event: message_stop
                    data: {"type":"message_stop"}

                    """);
        } finally {
            client.close();
        }
    }

    @Test
    void doneMarkerCannotOverrideTruncation() {
        assertIncomplete(new DeepSeekModelProvider(properties, json), """
                data: {"choices":[{"delta":{"content":"visible"}}]}

                data: {"choices":[{"delta":{},"finish_reason":"length"}]}

                data: [DONE]

                """);
        assertIncomplete(new GeminiModelProvider(properties, json), """
                data: {"candidates":[{"content":{"parts":[{"text":"visible"}]}}]}

                data: {"candidates":[{"finishReason":"MAX_TOKENS"}]}

                data: [DONE]

                """);
    }

    private void assertIncomplete(ModelProvider provider, String response) {
        streamOverride = response;
        var chunks = new ArrayList<String>();
        var request = ModelRequest.builder().model("fixture-model").maxOutputTokens(5000)
                .addUserMessage("write").build();
        assertThrows(IllegalStateException.class, () -> provider.executeStream(request, chunks::add, StreamingControl.noop()),
                provider.id());
        assertEquals(List.of("visible"), chunks, provider.id());
    }

    @Test
    void openAiStreamsPublicSummarySeparatelyFromAnswer() {
        var chunks = new ArrayList<String>();
        var summaries = new ArrayList<String>();
        var control = new AgentRunControl("user", 1, "request");
        control.observeReasoningSummary((id, delta) -> summaries.add(id + "=" + delta));
        var request = ModelRequest.builder().model("gpt-5.4").maxOutputTokens(100).addUserMessage("write").build();

        var response = new OpenAiModelProvider(properties, json).executeStream(request, chunks::add, control);

        assertEquals(List.of("rs_1:0=visible summary"), summaries);
        assertEquals(List.of("visible", " ", "text"), chunks);
        assertEquals("visible text", response.getData());
        assertEquals("auto", seen.get(0).body().path("reasoning").path("summary").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = {"gpt-6-luna", "gpt-5.4", "gpt-5.6-luna", "gpt-6.2-sol", "gpt-6.3-astra", "minicpm5-15b-a2.5b"})
    void readsFinalSummariesEvenWhenTheAnswerAlreadyStreamed(String model) {
        var summaries = streamSummaries(model, """
                data: {"type":"response.output_text.delta","delta":"正文"}

                data: {"type":"response.completed","response":{"output":[{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"摘要一"},{"type":"summary_text","text":"摘要二"}]},{"type":"message","content":[{"type":"output_text","text":"正文"}]}]}}

                """);
        assertEquals(List.of("rs_1:0=摘要一", "rs_1:1=摘要二"), summaries);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            """
            {"type":"response.reasoning_summary_text.done","item_id":"rs_1","summary_index":0,"text":"摘要"}
            """,
            """
            {"type":"response.reasoning_summary_part.done","item_id":"rs_1","summary_index":0,"part":{"type":"summary_text","text":"摘要"}}
            """,
            """
            {"type":"response.output_item.done","output_index":0,"item":{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"摘要"}]}}
            """
    })
    void lunaCanReturnASummaryOnlyInADoneEvent(String done) {
        var summaries = streamSummaries("gpt-6-luna", "data: " + done + "\n" + """
                data: {"type":"response.output_text.delta","delta":"正文"}

                data: {"type":"response.completed","response":{}}

                """);
        assertEquals(List.of("rs_1:0=摘要"), summaries);
    }

    @Test
    void repeatedSnapshotsAppendOnlyMissingSummarySuffixesAndKeepItemsSeparate() {
        var summaries = streamSummaries("gpt-6-luna", """
                data: {"type":"response.reasoning_summary_text.delta","item_id":"rs_1","summary_index":0,"delta":"分"}

                data: {"type":"response.reasoning_summary_text.delta","item_id":"rs_1","summary_index":0,"delta":"析"}

                data: {"type":"response.reasoning_summary_text.done","item_id":"rs_1","summary_index":0,"text":"分析完成"}

                data: {"type":"response.reasoning_summary_part.done","item_id":"rs_1","summary_index":0,"part":{"type":"summary_text","text":"分析完成"}}

                data: {"type":"response.output_item.done","output_index":0,"item":{"id":"rs_1","type":"reasoning","summary":[{"type":"summary_text","text":"分析完成"}]}}

                data: {"type":"response.completed","response":{"output":[{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"分析完成。"}]},{"type":"reasoning","id":"rs_2","summary":[{"type":"summary_text","text":"分析完成。"}]},{"type":"message","content":[{"type":"output_text","text":"正文"}]}]}}

                """);
        assertEquals(List.of("rs_1:0=分", "rs_1:0=析", "rs_1:0=完成", "rs_1:0=。", "rs_2:0=分析完成。"), summaries);
    }

    @Test
    void summaryWithoutAnItemIdUsesItsOutputIndexAcrossEvents() {
        var summaries = streamSummaries("gpt-6-luna", """
                data: {"type":"response.reasoning_summary_text.delta","output_index":0,"summary_index":0,"delta":"甲"}

                data: {"type":"response.reasoning_summary_text.done","output_index":1,"summary_index":0,"text":"乙"}

                data: {"type":"response.completed","response":{"output":[{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"甲一"}]},{"type":"reasoning","summary":[{"type":"summary_text","text":"乙"}]},{"type":"message","content":[{"type":"output_text","text":"正文"}]}]}}

                """);
        assertEquals(List.of("output-0:0=甲", "output-1:0=乙", "output-0:0=一"), summaries);
    }

    @Test
    void emptySummaryOrPrivateFieldsNeverBecomeDisplayText() {
        var summaries = streamSummaries("gpt-6-luna", """
                data: {"type":"response.reasoning_text.delta","delta":"hidden"}

                data: {"type":"response.reasoning_summary_text.done","item_id":"rs_1","summary_index":0,"text":""}

                data: {"type":"response.completed","response":{"output":[{"type":"reasoning","id":"rs_1","summary":[],"content":[{"type":"reasoning_text","text":"hidden"}],"encrypted_content":"opaque"},{"type":"message","content":[{"type":"output_text","text":"正文"}]}]}}

                """);
        assertTrue(summaries.isEmpty());
    }

    private List<String> streamSummaries(String model, String stream) {
        streamOverride = stream;
        var settings = properties.settings("openai");
        settings.setPublicModelId(model);
        var summaries = new ArrayList<String>();
        var chunks = new ArrayList<String>();
        var control = new AgentRunControl("user", 1, "request");
        control.observeReasoningSummary((id, delta) -> summaries.add(id + "=" + delta));
        control.observeReasoningContent(delta -> summaries.add("raw=" + delta));
        var request = ModelRequest.builder().model(model).effort("high", "native")
                .maxOutputTokens(256).addUserMessage("write").build();
        var response = new OpenAiModelProvider(properties, json).executeStream(request, chunks::add, control, settings);
        assertEquals("auto", seen.get(0).body().at("/reasoning/summary").asText());
        assertEquals(List.of("正文"), chunks);
        assertEquals("正文", response.getData());
        return summaries;
    }

    @Test
    void readsPublicSummaryFromNonStreamingResponse() throws IOException {
        var request = ModelRequest.builder().model("gpt-6-luna").addUserMessage("write").build();
        var control = new AgentRunControl("user", 1, "request");
        var summaries = new ArrayList<String>();
        control.observeReasoningSummary((id, delta) -> summaries.add(id + "=" + delta));
        var output = new ModelStream(request, null, control);
        new OpenAiModelProvider(properties, json).decode(request, json.readTree("""
                {"output":[{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"摘要"}]},
                           {"type":"message","content":[{"type":"output_text","text":"正文"}]}]}
                """), output);
        assertEquals(List.of("rs_1:0=摘要"), summaries);
        assertEquals("正文", output.result().getData().text());
    }

    @Test
    void openAiRetriesWithoutSummaryWhenAnEndpointRejectsTheOption() {
        var control = new AgentRunControl("user", 1, "request");
        control.observeReasoningSummary((id, delta) -> {});
        var request = ModelRequest.builder().model("gpt-5-summary-unsupported")
                .maxOutputTokens(100).addUserMessage("write").build();

        var response = new OpenAiModelProvider(properties, json).executeStream(request, ignored -> {}, control);

        assertEquals("visible text", response.getData());
        assertEquals(2, seen.size());
        assertEquals("auto", seen.get(0).body().path("reasoning").path("summary").asText());
        assertFalse(seen.get(1).body().path("reasoning").has("summary"));
    }

    @Test
    void concurrentMessagesRequestsKeepEndpointAndCredentialTogether() {
        var sdk = new MessagesProviderConfiguration();
        var client = sdk.anthropicClient(properties);
        var provider = sdk.anthropicProvider(client, properties);
        var request = ModelRequest.builder().model("fixture").maxOutputTokens(64).addUserMessage("write").build();
        var headers = new CopyOnWriteArrayList<List<String>>();
        server.createContext("/rotated/", exchange -> {
            var incoming = exchange.getRequestHeaders();
            headers.add(List.of(exchange.getRequestURI().getPath(), String.join(",", incoming.get("x-api-key")),
                    String.join(",", incoming.get("anthropic-version"))));
            respond(exchange);
        });
        try {
            var futures = List.of("first", "second").stream().map(key -> CompletableFuture.runAsync(() -> {
                var settings = new AgentModelProperties.Provider(base + "/rotated/" + key, "fixture");
                settings.setChannelId(42L);
                settings.setApiKey(key);
                provider.verify(request, settings);
            })).toList();
            futures.forEach(CompletableFuture::join);
            assertEquals(2, headers.size());
            for (var key : List.of("first", "second")) {
                assertTrue(headers.contains(List.of("/rotated/" + key + "/v1/messages", key, "2023-06-01")));
            }
            assertEquals("visible", provider.execute(request).getData());
            assertEquals("/anthropic/v1/messages", seen.get(2).path());
            assertEquals("fixture-credential-anthropic", seen.get(2).auth());
        } finally {
            client.close();
        }
    }

    @Test
    void managedSnapshotReplacesStartupCredentialForAllProviders() {
        var sdk = new MessagesProviderConfiguration();
        var anthropic = sdk.anthropicClient(properties);
        var miniMax = sdk.miniMaxClient(properties);
        try {
            for (ModelProvider provider : List.of(new OpenAiModelProvider(properties, json),
                    new DeepSeekModelProvider(properties, json), sdk.anthropicProvider(anthropic, properties),
                    sdk.miniMaxProvider(miniMax, properties))) {
                var snapshot = new AgentModelProperties.Provider();
                var defaults = properties.settings(provider.id());
                snapshot.setBaseUrl(defaults.getBaseUrl());
                snapshot.setApiKey("rotated-fixture-" + provider.id());
                var request = ModelRequest.builder().model(defaults.getModel().getChat()).maxOutputTokens(5000)
                        .addUserMessage("write").build();
                assertEquals("visible", provider.execute(request, snapshot).getData());
                String expected = "rotated-fixture-" + provider.id();
                if (provider.id().equals("openai") || provider.id().equals("deepseek")) expected = "Bearer " + expected;
                assertEquals(expected, seen.get(seen.size() - 1).auth());
            }
        } finally {
            anthropic.close();
            miniMax.close();
        }
    }

    @Test
    void adminDiscoveryUsesSuppliedKeyAndSurfacesRejectionInsteadOfPresets() {
        var catalog = new ModelCatalogService(json);
        var settings = new AgentModelProperties.Provider();
        settings.setBaseUrl(properties.settings("deepseek").getBaseUrl());
        settings.setApiKey("temporary-credential");

        assertEquals("deepseek-flash", catalog.discoverForAdmin("deepseek", settings).models().get(0).id());
        assertEquals("Bearer temporary-credential", seen.get(seen.size() - 1).auth());
        settings.setApiKey("rejected-fixture");
        var error = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> catalog.discoverForAdmin("deepseek", settings));
        assertTrue(error.getReason().contains("检查 API Key"));
        assertFalse(error.getMessage().contains("rejected-fixture"));
    }

    private AiInvocationResult<String> invoke(ModelTaskExecutor engine, String id, String model, String effort) {
        return engine.execute(new ModelTask<Input, String>() {
            @Override public String taskCode() { return "fixture"; }
            @Override public ModelRequest createRequest(Input context) {
                return ModelRequest.builder().model("task-default").maxOutputTokens(5000)
                        .systemPrompt("write clearly").addUserMessage("write").build();
            }
            @Override public String parseResponse(String rawText) { return rawText; }
        }, new Input(new AgentModelSelection(id, model, effort)));
    }

    private void respond(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().toString();
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        if (auth == null) auth = exchange.getRequestHeaders().getFirst("x-api-key");
        byte[] request = exchange.getRequestBody().readAllBytes();
        JsonNode body = request.length == 0 ? json.createObjectNode() : json.readTree(request);
        seen.add(new ObservedRequest(path, auth, body));

        boolean stream = body.path("stream").asBoolean() || path.contains(":streamGenerateContent?");
        String model = body.path("model").asText("test");
        if (path.equals("/llama/v1/responses")) {
            for (var item : body.path("input")) {
                if ("assistant".equals(item.path("role").asText()) && !"message".equals(item.path("type").asText())) {
                    exchange.sendResponseHeaders(400, -1);
                    exchange.close();
                    return;
                }
            }
            path = "/openai/v1/responses";
        }
        String result;
        if (stream && streamOverride != null) {
            result = streamOverride;
        } else if (path.equals("/gemini/v1beta/models?key=fixture-credential-gemini")) {
            result = """
                {"models":[{"name":"models/gemini-4-carbon","displayName":"Gemini Carbon","outputTokenLimit":8192,"inputTokenLimit":1048576,
                 "supportedGenerationMethods":["generateContent"]},
                 {"name":"models/embedding","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"next+page"}
                """;
        } else if (path.equals("/gemini/v1beta/models?key=fixture-credential-gemini&pageToken=next%2Bpage")) {
            result = """
                {"models":[{"name":"models/gemini-other","supportedGenerationMethods":["generateContent"]}]}
                """;
        } else if (path.startsWith("/gemini/v1beta/models/gemini-4-carbon:") && stream) {
            result = """
                data: {"candidates":[{"content":{"parts":[{"thought":true,"text":"hidden"},{"text":"visible"}]}}]}

                data: {"candidates":[{"content":{"parts":[{"text":" text"}]},"finishReason":"STOP"}],
                data:  "usageMetadata":{"promptTokenCount":2,"candidatesTokenCount":3,"cachedContentTokenCount":1}}

                """;
        } else if (path.startsWith("/gemini/v1beta/models/gemini-4-carbon:generateContent?")) {
            result = """
                {"candidates":[{"content":{"parts":[{"thought":true,"text":"hidden"},{"text":"visible text"}]},"finishReason":"STOP"}],
                 "usageMetadata":{"promptTokenCount":2,"candidatesTokenCount":3,"cachedContentTokenCount":1}}
                """;
        } else if (path.equals("/openai/v1/models")) {
            result = "{\"data\":[{\"id\":\"gpt-5.4\"},{\"id\":\"text-embedding-3-small\"}]}";
        } else if (path.equals("/deepseek/models") && "Bearer rejected-fixture".equals(auth)) {
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
            return;
        } else if (path.equals("/deepseek/models")) {
            result = "{\"data\":[{\"id\":\"deepseek-flash\",\"effort\":{\"supported_levels\":[\"low\",\"high\",\"max\"]}}]}";
        } else if (path.equals("/anthropic/v1/models")) {
            result = """
                {"has_more":true,"last_id":"claude-sonnet-4-6","data":[{"id":"claude-sonnet-4-6",
                 "capabilities":{"effort":{"high":{"supported":true}},
                 "thinking":{"types":{"adaptive":{"supported":true},"disabled":{"supported":true}}}}}]}
                """;
        } else if (path.equals("/anthropic/v1/models?after_id=claude-sonnet-4-6")) {
            result = "{\"has_more\":false,\"data\":[{\"id\":\"claude-opus-4-6\"}]}";
        } else if (path.equals("/openai/v1/responses") && stream) {
            if ("gpt-5-summary-unsupported".equals(model) && body.path("reasoning").has("summary")) {
                byte[] error = "{\"error\":{\"param\":\"reasoning.summary\",\"message\":\"Unsupported parameter\"}}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(400, error.length);
                try (var output = exchange.getResponseBody()) {
                    output.write(error);
                }
                return;
            }
            result = """
                data: {"type":"response.reasoning_text.delta","delta":"hidden"}

                data: {"type":"response.reasoning_summary_text.delta","item_id":"rs_1","summary_index":0,"delta":"visible summary"}

                data: {"type":"response.output_text.delta","delta":"visible"}

                data: {"type":"response.output_text.delta","delta":" "}

                data: {"type":"response.output_text.delta","delta":"text"}

                data: {"type":"response.completed","response":{"model":"fixture-model","usage":{"input_tokens":2,"output_tokens":3,"input_tokens_details":{"cached_tokens":0,"cache_write_tokens":1}}}}

                """;
        } else if (path.equals("/openai/v1/responses")) {
            result = "{\"output\":[{\"content\":[{\"type\":\"output_text\",\"text\":\"visible\"}]}]}";
        } else if (path.equals("/deepseek/chat/completions") && stream) {
            result = """
                data: {"choices":[{"delta":{"reasoning_content":"hidden"}}]}

                data: {"choices":[{"delta":{"reasoning_content":"more hidden reasoning"}}]}

                data: {"choices":[{"delta":{"content":"visible"}}]}

                data: {"choices":[{"delta":{"content":" "}}]}

                data: {"choices":[{"delta":{"content":"text"}}],"usage":{"prompt_tokens":2,"completion_tokens":3,"prompt_cache_hit_tokens":1}}

                data: [DONE]

                """;
        } else if (path.equals("/deepseek/chat/completions")) {
            result = "{\"choices\":[{\"message\":{\"reasoning_content\":\"hidden\",\"content\":\"visible\"}}]}";
        } else if (path.endsWith("/v1/messages") && stream) {
            result = """
                event: message_start
                data: {"type":"message_start","message":{"id":"m1","type":"message","role":"assistant","model":"fixture-model","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":2,"output_tokens":0,"cache_creation_input_tokens":4,"cache_read_input_tokens":5}}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"hidden"}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"visible"}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":" "}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"text"}}

                event: message_delta
                data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":3}}

                event: message_stop
                data: {"type":"message_stop"}

                """;
        } else if (path.endsWith("/v1/messages")) {
            result = """
                {"id":"m1","type":"message","role":"assistant","model":"%s",
                 "content":[{"type":"thinking","thinking":"hidden","signature":"test"},{"type":"text","text":"visible"}],
                 "stop_reason":"end_turn","stop_sequence":null,"usage":{"input_tokens":2,"output_tokens":3}}
                """.formatted(model);
        } else {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", stream ? "text/event-stream" : "application/json");
        byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private record ObservedRequest(String path, String auth, JsonNode body) {}
}
