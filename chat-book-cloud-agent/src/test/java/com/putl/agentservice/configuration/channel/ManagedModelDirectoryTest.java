package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.api.http.ModelCatalogController;
import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.dispatch.InMemoryProviderPermits;
import com.putl.agentservice.client.engine.dispatch.ModelCallScheduler;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.provider.ModelProvider;
import com.putl.agentservice.client.engine.response.ModelStream;
import com.putl.agentservice.client.engine.response.ModelEvent;
import com.putl.agentservice.client.engine.provider.ModelProviderRegistry;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelDispatchProperties;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.operations.ModelUsageMetrics;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static com.putl.agentservice.configuration.channel.ModelDirectory.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ManagedModelDirectoryTest {
    private record Input(AgentModelSelection selection) implements ModelTask.Options {}
    private static final AgentModelSelection FIXED = new AgentModelSelection("codex", "writer", "low");
    private final ModelDirectoryRepository repository = mock(ModelDirectoryRepository.class);
    private final ChannelCredentials credentials = mock(ChannelCredentials.class);
    private final AgentModelProperties.Provider settings = new AgentModelProperties.Provider();
    private final AtomicReference<ModelDirectory> published = new AtomicReference<>();

    ManagedModelDirectoryTest() {
        when(repository.state()).thenAnswer(invocation -> published.get().state());
        when(repository.load()).thenAnswer(invocation -> published.get());
        when(credentials.settings(any(), eq("openai"), eq(null))).thenReturn(settings);
    }

    @Test
    void deploymentOverridesApplyOnlyToTheConfiguredChannelModelAndCapability() {
        var source = new MapConfigurationPropertySource(Map.of(
                "agent.ai.capabilities[0].channel-id", "42",
                "agent.ai.capabilities[0].upstream-model-id", "Qwen3.5-4B",
                "agent.ai.capabilities[0].native-tools", "false"));
        var deployment = new Binder(source).bind("agent.ai", AgentModelProperties.class).get();
        var resolver = new ChannelCredentials(null, null, deployment, new ChannelManagementProperties());
        var channel = new Channel(42L, "openai", "test", "test", ChannelCredentials.PROVIDER_DEFAULT,
                "http://127.0.0.1:1234", true, 7L, true, null);
        var resolved = resolver.settings(channel, "openai", "test-only");
        assertEquals(7L, resolved.getConnectionVersion());
        assertFalse(resolved.allowsFormat("Qwen3.5-4B", true));
        assertTrue(resolved.allowsFormat("Qwen3.5-4B", false));
        assertTrue(resolved.allowsFormat("another-model", true));
    }

    @Test
    void usesTheSamePublishedDirectoryForWebAndExecutionAndRejectsAfterAnotherNodeUpdates() {
        published.set(directory(1L, true, true, 1L));
        var webNode = new ManagedModelDirectory(repository, credentials);
        var workerNode = new ManagedModelDirectory(repository, credentials);
        var web = new ModelCatalogController(webNode);
        assertEquals("writer", web.models("openai").getData().models().get(0).id());
        assertEquals(262_144, web.models("openai").getData().models().get(0).contextWindowTokens());
        assertEquals("openai", web.providers().getData().defaultProviderId());

        var provider = mock(ModelProvider.class);
        when(provider.id()).thenReturn("openai");
        org.mockito.Mockito.doAnswer(call -> {
            ModelStream stream = call.getArgument(2);
            stream.accept(new ModelEvent.TextDelta("ok"));
            stream.accept(new ModelEvent.Completed("writer-v2", 1, 1, null));
            return null;
        }).when(provider).generate(any(), eq(settings), any());
        var limits = new ModelDispatchProperties();
        try (var scheduler = new ModelCallScheduler(limits, new InMemoryProviderPermits(limits))) {
            var executor = new ModelTaskExecutor(new ModelProviderRegistry(List.of(provider)), workerNode, scheduler, mock(ModelUsageMetrics.class));
            var context = new Input(FIXED);

            assertEquals("ok", executor.execute(task(), context).getData());
            assertEquals("writer", settings.getPublicModelId());
            verify(provider).generate(argThat(request -> request.getModel().equals("writer-v2")
                    && request.getEffort().equals("low") && request.getMaxOutputTokens() == 512), eq(settings), any());

            published.set(directory(2L, true, false, 1L));
            assertThrows(ModelDispatchException.class, () -> executor.execute(task(), context));
            assertThrows(ResponseStatusException.class, () -> web.models("openai"));
            verify(provider, times(1)).generate(any(), eq(settings), any());
        }
    }

    @Test
    void routesCommentReadingToItsDefaultOrInheritsChat() {
        var initial = directory(1L, true, true, 1L);
        published.set(initial);
        var directory = new ManagedModelDirectory(repository, credentials);
        assertEquals(List.of(new ModelTarget("openai", "writer")), directory.targets(null, "article_reading"));

        var explicit = new Model(3, "openai", "comment-model", "Comment model", 1L, true);
        var binding = new Binding(1, 3, "comment-upstream", true,
                new ModelCatalogService.Model("comment-upstream", "Comment", List.of(), null, null, 400_000),
                "CALL", 1L, Instant.now());
        published.set(new ModelDirectory(new State(2L, true, "openai"), initial.providers(), initial.channels(),
                List.of(initial.models().get(0), explicit), List.of(initial.bindings().get(0), binding),
                List.of(initial.defaults().get(0), new TaskDefault("openai", COMMENT_READING, 3)),
                List.of(new UpstreamContextWindow(1, "comment-upstream", 123_000),
                        new UpstreamContextWindow(2, "writer-v2", 42_000))));
        assertEquals(List.of(new ModelTarget("openai", "comment-model")), directory.targets(null, "article_reading"));
        assertEquals(List.of(new ModelTarget("openai", "writer")), directory.targets(null, "discussion_chat"));
        assertEquals(123_000, directory.resolveTarget(new ModelTarget("openai", "comment-model")).metadata().contextWindowTokens());
        assertEquals(123_000, published.get().modelContextWindows().get(3L));
        assertEquals(262_144, directory.resolveTarget(new ModelTarget("openai", "writer")).metadata().contextWindowTokens());
    }

    @Test
    void rejectsVerificationFromAReplacedCredential() {
        published.set(directory(2L, true, true, 2L));
        var directory = new ManagedModelDirectory(repository, credentials);
        assertThrows(ModelDispatchException.class, () -> directory.resolveTarget(new ModelTarget("openai", "writer")));
        verifyNoInteractions(credentials);
    }

    @Test
    void unpublishedDirectoryBlocksPublicCatalogAndRoutingWithoutCredentialFallback() {
        published.set(directory(1L, false, true, 1L));
        var directory = new ManagedModelDirectory(repository, credentials);
        var web = new ModelCatalogController(directory);
        assertEquals(ModelDispatchException.Code.MODEL_DIRECTORY_NOT_READY,
                assertThrows(ModelDispatchException.class, () -> web.models("openai")).code());
        assertEquals(ModelDispatchException.Code.MODEL_DIRECTORY_NOT_READY,
                assertThrows(ModelDispatchException.class, () -> directory.targets(FIXED, "discussion_chat")).code());
        verifyNoInteractions(credentials);
    }

    @Test
    void autoReplansAnUnavailableTargetBeforeSendingAnyRequestToIt() {
        var directory = mock(ManagedModelDirectory.class);
        var auto = new AgentModelSelection(null, null, null, AgentModelSelection.Mode.AUTO);
        var removed = new ModelTarget("openai", "writer");
        var available = new ModelTarget("deepseek", "writer");
        when(directory.targets(auto, "discussion_chat")).thenReturn(List.of(removed, available));
        when(directory.resolveTarget(removed))
                .thenThrow(new ModelDispatchException(ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE));
        var metadata = new ModelCatalogService.Model("writer", "Writer", List.of(), null, null);
        when(directory.resolveTarget(available))
                .thenReturn(new ManagedModelDirectory.ResolvedModel("deepseek", "writer-alias", metadata, settings, 12L));
        var provider = mock(ModelProvider.class);
        when(provider.id()).thenReturn("deepseek");
        org.mockito.Mockito.doAnswer(call -> {
            ModelStream stream = call.getArgument(2);
            stream.accept(new ModelEvent.TextDelta("ok"));
            stream.accept(new ModelEvent.Completed("writer-alias", 1, 1, null));
            return null;
        }).when(provider).generate(any(), eq(settings), any());

        var limits = new ModelDispatchProperties();
        try (var scheduler = new ModelCallScheduler(limits, new InMemoryProviderPermits(limits))) {
            var executor = new ModelTaskExecutor(new ModelProviderRegistry(List.of(provider)), directory, scheduler, mock(ModelUsageMetrics.class));
            assertEquals("ok", executor.execute(task(), new Input(auto)).getData());
            verify(provider).generate(argThat(request -> request.getModel().equals("writer-alias")), eq(settings), any());
        }
    }

    private ModelDirectory directory(long revision, boolean managed, boolean enabled, long connectionVersion) {
        return new ModelDirectory(new State(revision, managed, "openai"),
                List.of(new Provider("openai", "openai", "OpenAI", true)),
                List.of(new Channel(1, "openai", "primary", "Primary", "provider-default", null,
                        enabled, connectionVersion, true, null)),
                List.of(new Model(2, "openai", "writer", "Writer", 1L, true)),
                List.of(new Binding(1, 2, "writer-v2", true,
                        new ModelCatalogService.Model("writer-v2", "Writer", List.of("low"), null, 512),
                        "CATALOG", 1L, Instant.now())),
                List.of(new TaskDefault("openai", "chat", 2)), List.of());
    }

    private ModelTask<Input, String> task() {
        return new ModelTask<>() {
            @Override public String taskCode() { return "discussion_chat"; }
            @Override public ModelRequest createRequest(Input context) {
                return ModelRequest.builder().addUserMessage("hello").maxOutputTokens(1024).build();
            }
            @Override public String parseResponse(String rawText) { return rawText; }
        };
    }
}
