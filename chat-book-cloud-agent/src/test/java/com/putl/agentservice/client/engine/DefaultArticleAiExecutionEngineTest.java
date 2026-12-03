package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.provider.ArticleModelProvider;
import com.putl.agentservice.client.engine.provider.ArticleModelProviderFactory;
import com.putl.agentservice.client.engine.request.ArticleAiRequest;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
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

class DefaultArticleAiExecutionEngineTest {

    private final ArticleModelProvider anthropic = mock(ArticleModelProvider.class);
    private final ArticleModelProvider openai = mock(ArticleModelProvider.class);
    private ArticleModelProviderFactory factory;

    @BeforeEach
    void setUp() {
        when(anthropic.id()).thenReturn("anthropic");
        when(openai.id()).thenReturn("openai");
        factory = new ArticleModelProviderFactory(List.of(anthropic, openai));
        clearInvocations(anthropic, openai);
    }

    @Test
    void resolvesConfiguredProviderAndLegacyAlias() {
        assertSame(anthropic, factory.resolve("anthropic"));
        assertSame(openai, factory.resolve("openai"));
        assertSame(openai, factory.resolve("CODEX"));
        assertThrows(IllegalArgumentException.class, () -> factory.resolve("unknown"));
    }

    @Test
    void passesStreamingControlAndParsesCompleteTextWithMetadata() {
        AgentModelProperties properties = new AgentModelProperties();
        properties.setProvider("codex");
        DefaultArticleAiExecutionEngine engine = new DefaultArticleAiExecutionEngine(factory, properties, new ModelCatalogService(properties, new ObjectMapper()));
        ArticleAiRequest request = ArticleAiRequest.builder().model("configured-model").build();
        ArticleAiContext context = ArticleAiContext.builder().build();
        ArticleAiTask<Integer> task = numberTask(request);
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
        DefaultArticleAiExecutionEngine engine = new DefaultArticleAiExecutionEngine(factory, new AgentModelProperties(),
                new ModelCatalogService(new AgentModelProperties(), new ObjectMapper()));
        ArticleAiRequest request = ArticleAiRequest.builder().systemPrompt("静态任务格式").addUserMessage("计划数据").build();
        when(anthropic.execute(org.mockito.ArgumentMatchers.any(ArticleAiRequest.class))).thenAnswer(invocation -> {
            ArticleAiRequest sent = invocation.getArgument(0);
            assertEquals("静态任务格式\n\n写作状态：生成首稿", sent.getSystemPrompt());
            assertEquals("计划数据", sent.getMessages().get(0).getContent());
            return new AiInvocationResult<>("42", 1, 1, 1, "test");
        });

        assertEquals(42, engine.execute(numberTask(request),
                ArticleAiContext.builder().runtimeInstructions("写作状态：生成首稿").build()).getData());
    }

    @Test
    void skipsModelRequestWhenAlreadyCancelled() {
        DefaultArticleAiExecutionEngine engine = new DefaultArticleAiExecutionEngine(factory, new AgentModelProperties(),
                new ModelCatalogService(new AgentModelProperties(), new ObjectMapper()));
        StreamingControl control = mock(StreamingControl.class, CALLS_REAL_METHODS);
        when(control.isCancelled()).thenReturn(true);

        assertThrows(StreamingCancelledException.class, () -> engine.execute(
                numberTask(ArticleAiRequest.builder().build()), ArticleAiContext.builder().build(), null, control));

        verifyNoInteractions(anthropic, openai);
    }

    private ArticleAiTask<Integer> numberTask(ArticleAiRequest request) {
        return new ArticleAiTask<>() {
            @Override
            public String taskCode() {
                return "number-test";
            }

            @Override
            public ArticleAiRequest createRequest(ArticleAiContext context) {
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
