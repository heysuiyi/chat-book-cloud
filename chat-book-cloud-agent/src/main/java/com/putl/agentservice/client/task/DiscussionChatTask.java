package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.ModelTask;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static com.putl.agentservice.client.task.PromptText.notebookJson;
import static com.putl.agentservice.client.task.PromptText.prettyJson;

@Component
@RequiredArgsConstructor
public class DiscussionChatTask implements ModelTask<DiscussionChatTask.Input, AgentAssistantMessage> {
    private final ModelRequestFactory requests;
    private final ModelResponseParser parser;
    private final PromptTemplateLoader templates;
    private final AgentMessageAssembler messages;

    public record Input(List<AgentMessageDO> messages, NotebookSummary notebook, AgentModelSelection selection,
                        AtomicReference<ModelTarget> affinity, View view) implements ModelTask.Options {
        @Override
        public String instructions() {
            return view.instructions();
        }
    }

    public record View(String instructions, List<String> facts, List<ToolDescription> tools, DraftReadObservation draft) {}

    public Integer outputTokens() {
        return requests.chatOutputTokens();
    }

    @Override
    public String taskCode() {
        return "article_discuss";
    }

    @Override
    public boolean supportsStreaming() {
        return true;
    }

    @Override
    public ModelRequest createRequest(Input input) {
        ModelRequest.Builder builder = requests.chat(0.2, templates.load(PromptTemplates.DISCUSSION_CHAT) + "\n\n可用工具能力：\n"
                        + prettyJson(input.view().tools().stream()
                                .map(spec -> new Description(spec.name(), spec.description()))
                                .toList()));
        builder.addUserMessage("当前记事本数据:\n" + notebookJson(input.notebook()));
        if (input.view().draft() != null) {
            builder.addUserMessage("当前稿件读取结果，仅供本轮参考：\n" + prettyJson(input.view().draft()));
        }
        input.view().facts().forEach(builder::addUserMessage);
        messages.toArticleMessages(input.messages()).forEach(builder::addMessage);
        return builder.build();
    }

    private record Description(String name, String description) {}

    @Override
    public AgentAssistantMessage parseResponse(String rawText) {
        return parser.parseConversation(rawText);
    }
}
