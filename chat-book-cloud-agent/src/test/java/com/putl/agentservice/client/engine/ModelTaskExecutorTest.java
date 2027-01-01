package com.putl.agentservice.client.engine;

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
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelDispatchProperties;
import com.putl.agentservice.configuration.channel.ManagedModelDirectory;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.operations.ModelUsageMetrics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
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

class ModelTaskExecutorTest {
    private record Input(String instructions, AgentModelSelection selection, AtomicReference<ModelTarget> affinity)
            implements ModelTask.Options {
        Input(String instructions) { this(instructions, null, null); }
    }

    private final ModelProvider anthropic = mock(ModelProvider.class);
    private final ModelProvider openai = mock(ModelProvider.class);
    private final ManagedModelDirectory directory = mock(ManagedModelDirectory.class);
    private final ModelUsageMetrics usage = mock(ModelUsageMetrics.class);
    private final AgentModelProperties.Provider settings = new AgentModelProperties.Provider();
    private ModelProviderRegistry providerRegistry;
    private ModelCallScheduler scheduler;
    private ModelTaskExecutor engine;

    @BeforeEach
    void setUp() {
        when(anthropic.id()).thenReturn("anthropic");
        when(openai.id()).thenReturn("openai");
        providerRegistry = new ModelProviderRegistry(List.of(anthropic, openai));
        clearInvocations(anthropic, openai);
        var limits = new ModelDispatchProperties();
        scheduler = new ModelCallScheduler(limits, new InMemoryProviderPermits(limits));
        engine = new ModelTaskExecutor(providerRegistry, directory, scheduler, usage);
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
        Input context = new Input(null);
        ModelTask<Input, Integer> task = numberTask(request);
        StreamingControl control = StreamingControl.noop();
        List<String> chunks = new ArrayList<>();
        Consumer<String> consumer = chunks::add;

        org.mockito.Mockito.doAnswer(invocation -> {
            assertEquals("configured-model", invocation.getArgument(0, ModelRequest.class).getModel());
            ModelStream stream = invocation.getArgument(2);
            org.junit.jupiter.api.Assertions.assertTrue(stream.streaming());
            stream.accept(new ModelEvent.TextDelta("4"));
            stream.accept(new ModelEvent.TextDelta("2"));
            stream.accept(new ModelEvent.Completed("configured-model", 10, 2, null));
            return null;
        }).when(openai).generate(any(), eq(settings), any());

        AiInvocationResult<Integer> result = engine.execute(task, context, consumer, control);

        assertEquals(List.of("4", "2"), chunks);
        assertEquals(42, result.getData());
        assertEquals(10, result.getTokenInput());
        assertEquals(2, result.getTokenOutput());
        org.junit.jupiter.api.Assertions.assertTrue(result.getLatencyMs() >= 0);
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
        org.mockito.Mockito.doAnswer(invocation -> {
            ModelRequest sent = invocation.getArgument(0);
            assertEquals("静态任务格式\n\n写作状态：生成首稿", sent.getSystemPrompt());
            assertEquals("计划数据", sent.getMessages().get(0).getContent());
            ModelStream stream = invocation.getArgument(2);
            stream.accept(new ModelEvent.TextDelta("42"));
            stream.accept(new ModelEvent.Completed("test", 1, 1, null));
            return null;
        }).when(anthropic).generate(any(), eq(settings), any());

        assertEquals(42, engine.execute(numberTask(request),
                new Input("写作状态：生成首稿")).getData());
    }

    @Test
    void skipsModelRequestWhenAlreadyCancelled() {
        StreamingControl control = mock(StreamingControl.class, CALLS_REAL_METHODS);
        when(control.isCancelled()).thenReturn(true);

        assertThrows(StreamingCancelledException.class, () -> engine.execute(
                numberTask(ModelRequest.builder().build()), new Input(null), null, control));

        verifyNoInteractions(directory, anthropic, openai, usage);
    }

    @Test
    void usesManagedDefaultAndStopsBeforeCallingAnUnavailableProvider() {
        var target = configureRoute("openai", "managed-model");
        org.mockito.Mockito.doAnswer(call -> {
            ModelRequest sent = call.getArgument(0);
            assertEquals("managed-model", sent.getModel());
            ModelStream stream = call.getArgument(2);
            stream.accept(new ModelEvent.TextDelta("42"));
            stream.accept(new ModelEvent.Completed("managed-model", 1, 1, null));
            return null;
        }).when(openai).generate(any(), eq(settings), any());
        var task = numberTask(ModelRequest.builder().model("deployment-default").maxOutputTokens(3000).build());
        var context = new Input(null);

        assertEquals(42, engine.execute(task, context).getData());
        when(directory.resolveTarget(target)).thenThrow(new ModelDispatchException(ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE));
        assertThrows(ModelDispatchException.class, () -> engine.execute(task, context));
        org.mockito.Mockito.verify(openai).generate(any(), eq(settings), any());
        verifyNoInteractions(anthropic);
    }

    @Test
    void rejectsAnOversizedRequestBeforeCallingOrBillingTheSelectedProvider() {
        var target = configureRoute("openai", "small");
        var metadata = new ModelCatalogService.Model("small", "small", List.of(), null, 250, 1000);
        when(directory.resolveTarget(target)).thenReturn(new ManagedModelDirectory.ResolvedModel(
                "openai", "small", metadata, settings, 12L));
        var task = numberTask(ModelRequest.builder().maxOutputTokens(250).addUserMessage("稿".repeat(750)).build());

        var failure = assertThrows(ModelDispatchException.class, () -> engine.execute(task, new Input(null)));

        assertEquals(ModelDispatchException.Code.MODEL_CONTEXT_LIMIT, failure.code());
        verifyNoInteractions(anthropic, openai, usage);
    }

    @Test
    void resolvesAutoEffortAgainstTheChosenRouteAndKeepsDefaultsForUnsupportedModels() {
        var target = new ModelTarget("openai", "writing");
        when(directory.targets(any(), eq("number-test"))).thenReturn(List.of(target));
        var task = numberTask(ModelRequest.builder().build());
        var efforts = new ArrayList<String>();
        org.mockito.Mockito.doAnswer(call -> {
            ModelRequest sent = call.getArgument(0);
            efforts.add(sent.getEffort());
            assertEquals(sent.getEffort() == null ? null : "native", sent.getThinkingMode());
            ModelStream stream = call.getArgument(2);
            stream.accept(new ModelEvent.TextDelta("42"));
            stream.accept(new ModelEvent.Completed("writing", 1, 1, null));
            return null;
        }).when(openai).generate(any(), eq(settings), any());
        for (List<String> levels : List.of(List.of("low", "medium", "high"), List.of("none", "low", "high", "max"),
                List.of("minimal", "medium", "xhigh"), List.<String>of())) {
            var model = new ModelCatalogService.Model("writing", "writing", levels, "native", null);
            when(directory.resolveTarget(target)).thenReturn(new ManagedModelDirectory.ResolvedModel(
                    "openai", "writing", model, settings, 12L));
            for (String preference : List.of("low", "medium", "high")) {
                var auto = new AgentModelSelection(null, null, preference, AgentModelSelection.Mode.AUTO);
                assertEquals(42, engine.execute(task, new Input(null, auto, null)).getData());
            }
        }
        var budget = new ModelCatalogService.Model("writing", "writing", List.of("medium"), "budget", 1024);
        when(directory.resolveTarget(target)).thenReturn(new ManagedModelDirectory.ResolvedModel(
                "openai", "writing", budget, settings, 12L));
        var auto = new AgentModelSelection(null, null, "medium", AgentModelSelection.Mode.AUTO);
        engine.execute(numberTask(ModelRequest.builder().maxOutputTokens(2000).build()), new Input(null, auto, null));
        assertEquals(java.util.Arrays.asList("low", "medium", "high", "low", "high", "max",
                "minimal", "medium", "xhigh", null, null, null, null), efforts);
    }

    @Test
    void rejectsFixedIdentifiersAndVendorSpecificEffortsInAutoAndKeepsFixedValidationStrict() {
        assertThrows(IllegalArgumentException.class,
                () -> new AgentModelSelection(null, null, "max", AgentModelSelection.Mode.AUTO));
        assertThrows(IllegalArgumentException.class,
                () -> new AgentModelSelection("openai", "writing", "medium", AgentModelSelection.Mode.AUTO));
        var fixed = new AgentModelSelection("openai", "writing", "high", AgentModelSelection.Mode.FIXED);
        var target = configureRoute("openai", "writing");
        when(directory.targets(fixed, "number-test")).thenReturn(List.of(target));
        assertThrows(IllegalArgumentException.class, () -> engine.execute(numberTask(ModelRequest.builder().build()),
                new Input(null, fixed, null)));
        verifyNoInteractions(openai, usage);
    }

    @Test
    void automaticRoutingSkipsSmallWindowsBeforePinningAndRechecksThePinnedRouteOnContinuation() {
        var auto = new AgentModelSelection(null, null, null, AgentModelSelection.Mode.AUTO);
        var small = new ModelCatalogService.Model("small", "small", List.of(), null, 100, 1000);
        var large = new ModelCatalogService.Model("large", "large", List.of(), null, 200, 3000);
        var first = new ModelTarget("anthropic", "small");
        var second = new ModelTarget("openai", "large");
        when(directory.candidates(auto, "number-test")).thenReturn(List.of(small, large));
        when(directory.targets(auto, "number-test")).thenReturn(List.of(first, second));
        when(directory.resolveTarget(first)).thenReturn(new ManagedModelDirectory.ResolvedModel(
                "anthropic", "small", small, settings, 1L));
        when(directory.resolveTarget(second)).thenReturn(new ManagedModelDirectory.ResolvedModel(
                "openai", "large", large, settings, 2L));
        org.mockito.Mockito.doAnswer(call -> {
            assertEquals(200, call.getArgument(0, ModelRequest.class).getMaxOutputTokens());
            ModelStream stream = call.getArgument(2);
            stream.accept(new ModelEvent.TextDelta("42"));
            stream.accept(new ModelEvent.Completed("large", 1, 1, null));
            return null;
        }).when(openai).generate(any(), eq(settings), any());
        var context = new Input(null, auto, new AtomicReference<>());
        var request = ModelRequest.builder().maxOutputTokens(3000).addUserMessage("文".repeat(1500)).build();

        assertEquals(2800, engine.budget(auto, "number-test", 3000).orElseThrow().available());
        assertEquals(42, engine.execute(numberTask(request), context).getData());
        assertEquals(second, context.affinity().get());
        var longer = numberTask(request.withInstructions("要求".repeat(1500)));
        var failure = assertThrows(ModelDispatchException.class, () -> engine.execute(longer, context));

        assertEquals(ModelDispatchException.Code.MODEL_CONTEXT_LIMIT, failure.code());
        verify(directory).targets(auto, "number-test");
        verify(openai).generate(any(), eq(settings), any());
        verifyNoInteractions(anthropic);
    }

    private ModelTarget configureRoute(String vendor, String model) {
        var target = new ModelTarget(vendor, model);
        when(directory.targets(null, "number-test")).thenReturn(List.of(target));
        when(directory.resolveTarget(target)).thenReturn(new ManagedModelDirectory.ResolvedModel(
                vendor, model, new ModelCatalogService.Model(model, model, List.of(), null, null), settings, 12L));
        return target;
    }

    private ModelTask<Input, Integer> numberTask(ModelRequest request) {
        return new ModelTask<>() {
            @Override
            public String taskCode() {
                return "number-test";
            }

            @Override
            public ModelRequest createRequest(Input context) {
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
