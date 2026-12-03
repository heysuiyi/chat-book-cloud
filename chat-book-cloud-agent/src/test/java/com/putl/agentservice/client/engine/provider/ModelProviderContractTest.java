package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.DefaultModelTaskExecutor;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.MessagesProviderConfiguration;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelProviderContractTest {

    private final ObjectMapper json = new ObjectMapper();
    private final List<ObservedRequest> seen = new CopyOnWriteArrayList<>();
    private final AgentModelProperties properties = new AgentModelProperties();
    private HttpServer server;
    private String base;

    @BeforeEach
    void startLocalProviderFixtures() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        for (String id : List.of("openai", "deepseek", "anthropic", "minimax")) {
            var settings = properties.settings(id);
            settings.setBaseUrl(base + "/" + id);
            settings.setApiKey("fixture-credential-" + id);
        }
    }

    @AfterEach
    void stopFixtures() {
        server.stop(0);
    }

    @Test
    void registersFourConcreteVendorAdaptersInSpring() {
        new ApplicationContextRunner()
                .withUserConfiguration(MessagesProviderConfiguration.class, ModelProviderRegistry.class,
                        OpenAiModelProvider.class, DeepSeekModelProvider.class)
                .withBean(ObjectMapper.class, () -> new ObjectMapper())
                .run(context -> {
                    assertEquals(4, context.getBeansOfType(ModelProvider.class).size());
                    ModelProviderRegistry factory = context.getBean(ModelProviderRegistry.class);
                    assertInstanceOf(MiniMaxModelProvider.class, factory.resolve("minimax"));
                    assertInstanceOf(DeepSeekModelProvider.class, factory.resolve("deepseek"));
                    assertInstanceOf(OpenAiModelProvider.class, factory.resolve("openai"));
                    assertInstanceOf(AnthropicModelProvider.class, factory.resolve("anthropic"));
                });
    }

    @Test
    void allProvidersUseTheirOwnCredentialsAndThinkingFormat() {
        MessagesProviderConfiguration sdk = new MessagesProviderConfiguration();
        var anthropic = sdk.anthropicClient(properties);
        var minimax = sdk.miniMaxClient(properties);
        try {
            var factory = new ModelProviderRegistry(List.of(
                    sdk.anthropicProvider(anthropic, properties), sdk.miniMaxProvider(minimax, properties),
                    new OpenAiModelProvider(properties, json), new DeepSeekModelProvider(properties, json)));
            var engine = new DefaultModelTaskExecutor(factory, properties, new ModelCatalogService(properties, json));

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
    void dynamicCatalogsProvideCapabilitiesAndMiniMaxUsesPresets() {
        var catalog = new ModelCatalogService(properties, json);

        assertEquals(List.of("gpt-5.4"), catalog.list("openai").models().stream().map(ModelCatalogService.Model::id).toList());
        assertEquals(List.of("none", "low", "high", "max"), catalog.list("deepseek").models().get(0).efforts());
        var claude = catalog.list("anthropic");
        assertEquals("dynamic", claude.source());
        assertEquals(2, claude.models().size());
        assertEquals(List.of("none", "high"), claude.models().get(0).efforts());
        assertEquals("preset", catalog.list("minimax").source());
        assertTrue(catalog.list("minimax").models().stream().anyMatch(model -> "MiniMax-M3.1-Flash".equals(model.id())));
        assertFalse(seen.stream().anyMatch(call -> call.path().startsWith("/minimax")));
        assertTrue(seen.stream().anyMatch(call -> call.path().contains("after_id=claude-sonnet-4-6")));
        assertFalse(json.valueToTree(catalog.providers()).toString().contains("fixture-credential"));
    }

    @Test
    void publicCatalogOmitsProvidersWithoutCredentials() {
        String unconfiguredProvider = properties.defaultProviderId();
        properties.settings(unconfiguredProvider).setApiKey("");
        var catalog = new ModelCatalogService(properties, json);
        var providers = catalog.providers();

        assertEquals(3, providers.providers().size());
        assertFalse(providers.providers().stream().anyMatch(provider -> provider.id().equals(unconfiguredProvider)));
        assertEquals(null, providers.defaultProviderId());
        var error = assertThrows(ResponseStatusException.class, () -> catalog.list(unconfiguredProvider));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        assertTrue(seen.isEmpty());
    }

    @Test
    void deepSeekStreamsVisibleTextAndUsageOnly() {
        var executor = new DeepSeekModelProvider(properties, json);
        var chunks = new ArrayList<String>();
        var response = executor.executeStream(ModelRequest.builder().model("deepseek-flash")
                .maxOutputTokens(100).addUserMessage("write").build(), chunks::add, StreamingControl.noop());
        assertEquals(List.of("visible", " ", "text"), chunks);
        assertEquals("visible text", response.getData());
        assertEquals(2, response.getTokenInput());
        assertEquals(3, response.getTokenOutput());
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
            }
        } finally {
            anthropic.close();
            minimax.close();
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
        var catalog = new ModelCatalogService(properties, json);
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

    private AiInvocationResult<String> invoke(DefaultModelTaskExecutor engine, String id, String model, String effort) {
        return engine.execute(new ModelTask<String>() {
            @Override public String taskCode() { return "fixture"; }
            @Override public ModelRequest createRequest(ModelTaskContext context) {
                return ModelRequest.builder().model("task-default").maxOutputTokens(5000)
                        .systemPrompt("write clearly").addUserMessage("write").build();
            }
            @Override public String parseResponse(String rawText) { return rawText; }
        }, ModelTaskContext.builder().modelSelection(new AgentModelSelection(id, model, effort)).build());
    }

    private void respond(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().toString();
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        if (auth == null) auth = exchange.getRequestHeaders().getFirst("x-api-key");
        byte[] request = exchange.getRequestBody().readAllBytes();
        JsonNode body = request.length == 0 ? json.createObjectNode() : json.readTree(request);
        seen.add(new ObservedRequest(path, auth, body));

        boolean stream = body.path("stream").asBoolean();
        String model = body.path("model").asText("test");
        String result;
        if (path.equals("/openai/v1/models")) {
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
            result = """
                data: {"type":"response.reasoning_text.delta","delta":"hidden"}

                data: {"type":"response.output_text.delta","delta":"visible"}

                data: {"type":"response.output_text.delta","delta":" "}

                data: {"type":"response.output_text.delta","delta":"text"}

                data: {"type":"response.completed","response":{"model":"fixture-model","usage":{"input_tokens":2,"output_tokens":3}}}

                """;
        } else if (path.equals("/openai/v1/responses")) {
            result = "{\"output\":[{\"content\":[{\"type\":\"output_text\",\"text\":\"visible\"}]}]}";
        } else if (path.equals("/deepseek/chat/completions") && stream) {
            result = """
                data: {"choices":[{"delta":{"reasoning_content":"hidden","content":"visible"}}]}

                data: {"choices":[{"delta":{"content":" "}}]}

                data: {"choices":[{"delta":{"content":"text"}}],"usage":{"prompt_tokens":2,"completion_tokens":3}}

                data: [DONE]

                """;
        } else if (path.equals("/deepseek/chat/completions")) {
            result = "{\"choices\":[{\"message\":{\"reasoning_content\":\"hidden\",\"content\":\"visible\"}}]}";
        } else if (path.endsWith("/v1/messages") && stream) {
            result = """
                event: message_start
                data: {"type":"message_start","message":{"id":"m1","type":"message","role":"assistant","model":"fixture-model","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":2,"output_tokens":0}}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"hidden"}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"visible"}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":" "}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"text"}}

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
