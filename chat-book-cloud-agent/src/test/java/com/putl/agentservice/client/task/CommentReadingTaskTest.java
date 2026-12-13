package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.interactionservice.api.dto.CommentReading;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CommentReadingTaskTest {
    @Test
    void sendsOnlyReadingContextAndParsesCitationNumbers() {
        var task = new CommentReadingTask(new AgentModelProperties(), new ModelRequestFactory(), null, null,
                new ModelResponseParser());
        String publicData = "{\"question\":\"如何核对？\",\"evidence\":[{\"paragraph\":2,\"quote\":\"按清单核对\"}]}";
        var request = task.createRequest(ModelTaskContext.builder()
                .currentContent(publicData).workspaceFacts(List.of("已关联文章")).instruction("写稿指令").build());

        assertThat(request.getMessages()).singleElement().satisfies(message -> {
            assertThat(message.getRole()).isEqualTo(ModelRequest.Role.USER);
            assertThat(message.getContent()).isEqualTo(publicData);
        });
        assertThat(request.getSystemPrompt()).doesNotContain("写稿指令");
        assertThat(task.parseResponse("""
                {"answer":"按清单核对","citations":[2],"insufficientEvidence":false}
                """)).isEqualTo(new CommentReading.Answer("按清单核对", List.of(2), false));
    }
}
