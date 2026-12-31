package com.putl.agentservice.client.engine.request;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ModelRequestTest {
    @Test
    void freezesMessagesOnceAndSharesOnlyImmutableHistoryWhenRouting() {
        var builder = ModelRequest.builder().model("base").temperature(0.2).systemPrompt("task")
                .addMessages(null).addMessages(Arrays.asList(null, ModelRequest.Message.of(null, null)))
                .addAssistantMessage("reply");
        var request = builder.build();
        var prepared = request.withInstructions("host");
        var routed = prepared.withModel("upstream", "high", "native", 200);
        builder.addUserMessage("next");
        assertEquals(3, builder.build().getMessages().size());
        assertEquals(2, request.getMessages().size());
        assertEquals(ModelRequest.Role.USER, request.getMessages().get(0).getRole());
        assertEquals("", request.getMessages().get(0).getContent());
        assertEquals("reply", request.getMessages().get(1).getContent());
        assertThrows(UnsupportedOperationException.class, () -> routed.getMessages().clear());
        assertSame(request.getMessages(), prepared.getMessages());
        assertSame(prepared.getMessages(), routed.getMessages());
        assertSame(request, request.withInstructions("  "));
        assertEquals("base", request.getModel());
        assertEquals("task", request.getSystemPrompt());
        assertEquals("task\n\nhost", routed.getSystemPrompt());
        assertEquals("upstream", routed.getModel());
        assertEquals("high", routed.getEffort());
        assertEquals("native", routed.getThinkingMode());
        assertEquals(200, routed.getMaxOutputTokens());
        assertEquals(0.2, routed.getTemperature());
    }
}
