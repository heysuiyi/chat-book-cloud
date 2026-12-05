package com.putl.agentservice.chat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChatTurnIntentTest {

    @ParameterizedTest
    @CsvSource({
            "Hi!, CONVERSATION",
            "今天好累，随便聊两句。, CONVERSATION",
            "这个 bug 真烦。, CONVERSATION",
            "刚才那个候选先别改了，聊点别的。, CONVERSATION",
            "你觉得这个结论为什么读起来别扭？, ADVICE",
            "只分析不修改：这段的逻辑, ADVICE",
            "你好，帮我重写结论。, WORKFLOW",
            "你觉得可以帮我改稿吗？, WORKFLOW",
            "先帮我写初稿，再随便聊聊。, WORKFLOW",
            "按这份资料改写结论，给我看候选。, WORKFLOW"
    })
    void identifiesDirectRepliesWithoutTreatingWorkRequestsAsGreeting(String input, ChatTurnIntent expected) {
        assertEquals(expected, ChatTurnIntent.classify(input));
    }
}
