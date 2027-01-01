package com.putl.agentservice.client.engine.response;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChatPreviewDecoderTest {
    private final List<String> deltas = new ArrayList<>();
    private final ChatPreviewDecoder decoder = new ChatPreviewDecoder(deltas::add);

    @Test
    void streamsMarkdownLinksAndSourceCodeWithoutWaitingForCompletion() {
        var parser = new ModelResponseParser();
        for (String markdown : List.of("[参考资料](https://example.org)\n下一行",
                "```js\n{\"content\":\"示例\"}\n```", "```\n一段文字\n```")) {
            var stream = new StringBuilder();
            var preview = new ChatPreviewDecoder(stream::append);
            markdown.chars().forEach(value -> preview.accept(String.valueOf((char) value)));
            assertEquals(markdown, stream.toString());
            assertEquals("raw_text", preview.mode());
            assertEquals(markdown, parser.parseConversation(markdown).getContent());
        }
    }

    @Test
    void splitsTagsAndKeepsWhitespaceWithoutReplayingFinalContent() {
        decoder.accept("<agent_pre");
        decoder.accept("view>先");
        decoder.accept(" \n");
        decoder.accept("看受众</agent_pre");
        decoder.accept("view><agent_final>{\"content\":\"先看受众\"}</agent_final>");

        assertEquals(List.of("先", " \n", "看受众"), deltas);
        assertEquals("tagged_preview", decoder.mode());
    }

    @Test
    void hidesFinalEnvelopeEvenWhenItStartsInTheMiddleOfRawText() {
        decoder.accept("正文");
        decoder.accept("。<agent_f");
        decoder.accept("inal>{\"content\":\"正文。\"}</agent_final>");

        assertEquals(List.of("正文", "。"), deltas);
        assertEquals("raw_text", decoder.mode());
    }

    @Test
    void streamsOnlyTopLevelContentAndWaitsForCompleteEscapes() {
        decoder.accept("<agent_f");
        decoder.accept("inal>{\"toolCall\":{\"arguments\":[{\"content\":\"秘密\"}]},\"content\":\"请");
        assertEquals(List.of("请"), deltas);
        decoder.accept("\\");
        decoder.accept("n\\u7");
        decoder.accept("70b\\uD83D");
        decoder.accept("\\uDE00\\\"一段\\\"\"}</agent_final>");

        assertEquals(List.of("请", "\n", "看", "😀\"一段\""), deltas);
        assertEquals("final_content", decoder.mode());
    }

    @Test
    void ignoresInternalActionsAndTagsInsideToolArguments() {
        String action = "{\"messageType\":\"tool_call\",\"toolCall\":"
                + "{\"content\":\"<agent_preview>工具参数</agent_preview>\"}}";
        action.chars().forEach(c -> decoder.accept(String.valueOf((char) c)));

        assertEquals(List.of(), deltas);
        assertEquals("none", decoder.mode());
    }

    @Test
    void missingPreviewCloseTagNeverExposesTheFollowingToolPayload() {
        decoder.accept("<agent_preview>请确认。<agent_f");
        decoder.accept("inal>{\"toolCall\":{\"content\":\"工具参数\"}}</agent_final>");
        assertEquals(List.of("请确认。"), deltas);
    }

    @Test
    void streamsFencedJsonBeforeClosingFence() {
        decoder.accept("`");
        decoder.accept("``json\n{\"content\":\"先");
        assertEquals(List.of("先"), deltas);
        decoder.accept("看稿件\"}\n```");

        assertEquals(List.of("先", "看稿件"), deltas);
        assertEquals("json_content", decoder.mode());
    }
}
