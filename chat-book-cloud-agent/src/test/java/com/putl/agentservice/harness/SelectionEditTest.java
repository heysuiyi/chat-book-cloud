package com.putl.agentservice.harness;

import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.EditorAssistResponse;
import com.putl.agentservice.workspace.WritingTool;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SelectionEditTest {
    @Test
    void returnsALongSelectionInOneCallWithWhitespaceIntact() {
        String original = "  原稿\n".repeat(15_000);
        String replacement = "\n修订版  ".repeat(15_000);
        var call = new DraftToolCall(WritingTool.PRECISE_EDIT_DRAFT.id(), null, null, null, null, null, null,
                replacement, null, null, null, null, original);
        var message = EditorAssistResponse.builder().toolCall(call).build();
        var response = new AiInvocationResult<>(message, 10, 20, 30, "editor");
        var calls = new AtomicInteger();

        var result = SelectionEdit.run(original, tools -> {
            calls.incrementAndGet();
            assertEquals(1, tools.size());
            assertEquals(call.name(), tools.get(0).name());
            return response;
        });

        assertEquals(1, calls.get());
        assertSame(response, result.invocation());
        assertEquals(replacement, result.replacement());
        assertNull(result.issue());
    }
}
