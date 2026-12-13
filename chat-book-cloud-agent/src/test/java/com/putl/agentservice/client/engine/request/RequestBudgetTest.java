package com.putl.agentservice.client.engine.request;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RequestBudgetTest {
    @Test
    void countsInstructionsHistoryAndEscapingAndAllowsAnExactFitWithOutputReserved() {
        var base = ModelRequest.builder().systemPrompt("格式").addUserMessage("问题").build();
        var history = ModelRequest.builder().systemPrompt("格式")
                .addMessage(ModelRequest.Message.of(ModelRequest.Role.ASSISTANT, "旧回复"))
                .addUserMessage("问题").build();
        var complete = history.withInstructions("检查 \"原稿\"\n😀");
        int input = Math.toIntExact(RequestBudget.estimate(complete));

        assertTrue(RequestBudget.estimate(history) > RequestBudget.estimate(base));
        assertTrue(input >= RequestBudget.estimate(history) + "检查 \"原稿\"\n😀".length() + 3);
        assertTrue(new RequestBudget(input + 100, 100).fits(complete));
        assertFalse(new RequestBudget(input + 100, 101).fits(complete));
    }
}
