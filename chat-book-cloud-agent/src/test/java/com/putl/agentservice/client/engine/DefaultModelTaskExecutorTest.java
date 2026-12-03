package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.provider.ModelProvider;
import com.putl.agentservice.client.engine.provider.ModelProviderRegistry;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.configuration.ManagedModelConfiguration;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DefaultModelTaskExecutorTest {

    private final ModelProvider anthropic = mock(ModelProvider.class);
    private final ModelProvider openai = mock(ModelProvider.class);
    private ModelProviderRegistry providerRegistry;

    @BeforeEach
    void setUp() {
        when(anthropic.id()).thenReturn("anthropic");
        when(openai.id()).thenReturn("openai");
        providerRegistry = new ModelProviderRegistry(List.of(anthropic, openai));
        clearInvocations(anthropic, openai);
    }

    @Test
    void resolvesConfiguredProviderAndLegacyAlias() {
        assertSame(anthropic, providerRegistry.resolve("anthropic"));
        assertSame(openai, providerRegistry.resolve("openai"));
        assertSame(openai, providerRegistry.resolve("CODEX"));
        assertThrows(IllegalArgumentException.class, () -> providerRegistry.resolve("unknown"));
    }

    @Test
    void passesStreamingControlAndParsesCompleteTextWithMetadata() {
        AgentModelProperties properties = new AgentModelProperties();
        properties.setProvider("codex");
        DefaultModelTaskExecutor engine = new DefaultModelTaskExecutor(providerRegistry, properties, new ModelCatalogService(properties, new ObjectMapper()));
        ModelRequest request = ModelRequest.builder().model("configured-model").build();
        ModelTaskContext context = ModelTaskContext.builder().build();
        ModelTask<Integer> task = numberTask(request);
        StreamingControl control = StreamingControl.noop();
        List<String> chunks = new ArrayList<>();
        Consumer<String> consumer = chunks::add;

        when(openai.executeStream(request, consumer, control)).thenAnswer(invocation -> {
            consumer.accept("4");
            consumer.accept("2");
            return new AiInvocationResult<>("42", 10, 2, 200, "configured-model");
        });

        AiInvocationResult<Integer> result = engine.execute(task, context, consumer, control);

        assertEquals(List.of("4", "2"), chunks);
        assertEquals(42, result.getData());
        assertEquals(10, result.getTokenInput());
        assertEquals(2, result.getTokenOutput());
        assertEquals(200, result.getLatencyMs());
        assertEquals("configured-model", result.getModel());
        verifyNoInteractions(anthropic);
    }

    @Test
    void combinesTaskPromptWithRuntimeInstructionsBeforeCallingProvider() {
        DefaultModelTaskExecutor engine = new DefaultModelTaskExecutor(providerRegistry, new AgentModelProperties(),
                new ModelCatalogService(new AgentModelProperties(), new ObjectMapper()));
        ModelRequest request = ModelRequest.builder().systemPrompt("静态任务格式").addUserMessage("计划数据").build();
        when(anthropic.execute(org.mockito.ArgumentMatchers.any(ModelRequest.class))).thenAnswer(invocation -> {
            ModelRequest sent = invocation.getArgument(0);
            assertEquals("静态任务格式\n\n写作状态：生成首稿", sent.getSystemPrompt());
            assertEquals("计划数据", sent.getMessages().get(0).getContent());
            return new AiInvocationResult<>("42", 1, 1, 1, "test");
        });

        assertEquals(42, engine.execute(numberTask(request),
                ModelTaskContext.builder().runtimeInstructions("写作状态：生成首稿").build()).getData());
    }

    @Test
    void skipsModelRequestWhenAlreadyCancelled() {
        DefaultModelTaskExecutor engine = new DefaultModelTaskExecutor(providerRegistry, new AgentModelProperties(),
                new ModelCatalogService(new AgentModelProperties(), new ObjectMapper()));
        StreamingControl control = mock(StreamingControl.class, CALLS_REAL_METHODS);
        when(control.isCancelled()).thenReturn(true);

        assertThrows(StreamingCancelledException.class, () -> engine.execute(
                numberTask(ModelRequest.builder().build()), ModelTaskContext.builder().build(), null, control));

        verifyNoInteractions(anthropic, openai);
    }

    @Test
    void usesManagedDefaultAndStopsBeforeCallingAnUnavailableProvider() {
        var properties = new AgentModelProperties();
        var managed = mock(ManagedModelConfiguration.class);
        when(managed.defaultProvider()).thenReturn("openai");
        var settings = properties.settings("openai");
        settings.getModel().setChat("managed-model");
        settings.setApiKey("fixture-credential");
        when(managed.provider("openai")).thenReturn(
                new ManagedModelConfiguration.ProviderSnapshot(2, true, settings, List.of(), null, null),
                new ManagedModelConfiguration.ProviderSnapshot(3, false, settings, List.of(), null, null));
        when(openai.execute(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.same(settings))).thenAnswer(call -> {
            ModelRequest sent = call.getArgument(0);
            assertEquals("managed-model", sent.getModel());
            return new AiInvocationResult<>("42", 1, 1, 1, "managed-model");
        });
        var engine = new DefaultModelTaskExecutor(providerRegistry, properties,
                new ModelCatalogService(properties, new ObjectMapper()), managed);
        var task = numberTask(ModelRequest.builder().model("deployment-default").maxOutputTokens(3000).build());
        var context = ModelTaskContext.builder().build();

        assertEquals(42, engine.execute(task, context).getData());
        assertThrows(IllegalStateException.class, () -> engine.execute(task, context));
        org.mockito.Mockito.verify(openai).execute(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.same(settings));
        verifyNoInteractions(anthropic);
    }

    private ModelTask<Integer> numberTask(ModelRequest request) {
        return new ModelTask<>() {
            @Override
            public String taskCode() {
                return "number-test";
            }

            @Override
            public ModelRequest createRequest(ModelTaskContext context) {
                return request;
            }

            @Override
            public Integer parseResponse(String rawText) {
                return Integer.valueOf(rawText);
            }

            @Override
            public boolean supportsStreaming() {
                return true;
            }
        };
    }
}
