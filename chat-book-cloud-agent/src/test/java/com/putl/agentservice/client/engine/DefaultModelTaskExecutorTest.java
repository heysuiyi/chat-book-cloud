package com.putl.agentservice.client.engine;

import com.putl.agentservice.operations.ModelUsageMetrics;
import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.dispatch.InMemoryProviderPermits;
import com.putl.agentservice.client.engine.dispatch.ModelCallScheduler;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.provider.ModelProvider;
import com.putl.agentservice.client.engine.provider.ModelProviderRegistry;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelDispatchProperties;
import com.putl.agentservice.configuration.channel.ManagedModelDirectory;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DefaultModelTaskExecutorTest {

    private final ModelProvider anthropic = mock(ModelProvider.class);
    private final ModelProvider openai = mock(ModelProvider.class);
    private final ManagedModelDirectory directory = mock(ManagedModelDirectory.class);
    private final ModelUsageMetrics usage = mock(ModelUsageMetrics.class);
    private final AgentModelProperties.Provider settings = new AgentModelProperties.Provider();
    private ModelProviderRegistry providerRegistry;
    private ModelCallScheduler scheduler;
    private DefaultModelTaskExecutor engine;

    @BeforeEach
    void setUp() {
        when(anthropic.id()).thenReturn("anthropic");
        when(openai.id()).thenReturn("openai");
        providerRegistry = new ModelProviderRegistry(List.of(anthropic, openai));
        clearInvocations(anthropic, openai);
        var limits = new ModelDispatchProperties();
        scheduler = new ModelCallScheduler(limits, new InMemoryProviderPermits(limits));
        engine = new DefaultModelTaskExecutor(providerRegistry, directory, scheduler, usage);
    }

    @AfterEach
    void closeScheduler() {
        scheduler.close();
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
        configureRoute("openai", "configured-model");
        ModelRequest request = ModelRequest.builder().model("configured-model").build();
        ModelTaskContext context = ModelTaskContext.builder().build();
        ModelTask<Integer> task = numberTask(request);
        StreamingControl control = StreamingControl.noop();
        List<String> chunks = new ArrayList<>();
        Consumer<String> consumer = chunks::add;

        when(openai.executeStream(any(), eq(consumer), any(), eq(settings))).thenAnswer(invocation -> {
            assertEquals("configured-model", invocation.getArgument(0, ModelRequest.class).getModel());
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
        assertEquals(new AiInvocationResult.ContextUsage("configured-model", 10, null), result.getContextUsage());
        verify(usage).record(eq("openai"), eq("configured-model"), eq(12L),
                org.mockito.ArgumentMatchers.argThat(raw -> raw.getTokenInput() == 10 && raw.getTokenOutput() == 2));
        verifyNoInteractions(anthropic);
    }

    @Test
    void combinesTaskPromptWithRuntimeInstructionsBeforeCallingProvider() {
        configureRoute("anthropic", "test");
        ModelRequest request = ModelRequest.builder().systemPrompt("静态任务格式").addUserMessage("计划数据").build();
        when(anthropic.execute(any(ModelRequest.class), eq(settings))).thenAnswer(invocation -> {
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
        StreamingControl control = mock(StreamingControl.class, CALLS_REAL_METHODS);
        when(control.isCancelled()).thenReturn(true);

        assertThrows(StreamingCancelledException.class, () -> engine.execute(
                numberTask(ModelRequest.builder().build()), ModelTaskContext.builder().build(), null, control));

        verifyNoInteractions(directory, anthropic, openai, usage);
    }

    @Test
    void usesManagedDefaultAndStopsBeforeCallingAnUnavailableProvider() {
        var target = configureRoute("openai", "managed-model");
        when(openai.execute(any(), eq(settings))).thenAnswer(call -> {
            ModelRequest sent = call.getArgument(0);
            assertEquals("managed-model", sent.getModel());
            return new AiInvocationResult<>("42", 1, 1, 1, "managed-model");
        });
        var task = numberTask(ModelRequest.builder().model("deployment-default").maxOutputTokens(3000).build());
        var context = ModelTaskContext.builder().build();

        assertEquals(42, engine.execute(task, context).getData());
        when(directory.resolveTarget(target)).thenThrow(new ModelDispatchException(ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE));
        assertThrows(ModelDispatchException.class, () -> engine.execute(task, context));
        org.mockito.Mockito.verify(openai).execute(any(), eq(settings));
        verifyNoInteractions(anthropic);
    }

    private ModelTarget configureRoute(String vendor, String model) {
        var target = new ModelTarget(vendor, model);
        when(directory.targets(null, "number-test")).thenReturn(List.of(target));
        when(directory.resolveTarget(target)).thenReturn(new ManagedModelDirectory.ResolvedModel(
                vendor, model, new ModelCatalogService.Model(model, model, List.of(), null, null), settings, 12L));
        return target;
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
