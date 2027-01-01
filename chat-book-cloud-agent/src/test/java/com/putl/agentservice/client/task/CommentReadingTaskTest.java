package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.JsonShape;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import com.putl.interactionservice.api.dto.CommentReading;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CommentReadingTaskTest {
    @Test
    void sendsOnlyReadingContextAndParsesCitationNumbers() {
        var task = new CommentReadingTask(new ModelRequestFactory(new AgentModelProperties()),
                new ModelResponseParser(), new PromptTemplateLoader());
        String publicData = "{\"question\":\"如何核对？\",\"evidence\":[{\"paragraph\":2,\"quote\":\"按清单核对\"}]}";
        var request = task.createRequest(publicData);

        assertThat(request.getMessages()).singleElement().satisfies(message -> {
            assertThat(message.getRole()).isEqualTo(ModelRequest.Role.USER);
            assertThat(message.getContent()).isEqualTo(publicData);
        });
        assertThat(request.getSystemPrompt()).doesNotContain("写稿指令");
        var examples = request.getSystemPrompt().lines().filter(line -> line.startsWith("{")).toList();
        var schema = request.withNativeFormat().getResponseSchema();
        assertThat(examples).hasSize(2).allSatisfy(line ->
                assertThat(JsonShape.accepts(schema, JsonUtil.parseTree(line))).isTrue());
        assertThat(task.parseResponse(examples.get(0)).citations()).containsExactly(7);
        assertThat(task.parseResponse(examples.get(1))).isEqualTo(new CommentReading.Answer("", List.of(), true));
        assertThat(task.parseResponse("""
                {"answer":"按清单核对","citations":[2],"insufficientEvidence":false}
                """)).isEqualTo(new CommentReading.Answer("按清单核对", List.of(2), false));
    }
}
