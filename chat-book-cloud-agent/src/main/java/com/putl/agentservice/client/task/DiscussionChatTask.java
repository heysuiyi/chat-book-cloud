package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import org.springframework.stereotype.Component;

@Component
public class DiscussionChatTask extends AbstractModelTask<AgentAssistantMessage> {

    /**
     * 构造文章对话任务
     *
     * @param properties            配置属性
     * @param requestFactory        请求工厂
     * @param promptTemplateService 提示词模板服务
     * @param agentMessageAssembler 消息转换器
     * @param aiResponseParser      AI 响应解析器
     */
    public DiscussionChatTask(AgentModelProperties properties,
                           ModelRequestFactory requestFactory,
                           PromptTemplateService promptTemplateService,
                           AgentMessageAssembler agentMessageAssembler,
                           ModelResponseParser aiResponseParser) {
        super(properties, requestFactory, promptTemplateService, agentMessageAssembler, aiResponseParser);
    }

    /**
     * 获取任务编码
     *
     * @return 任务编码
     */
    @Override
    public String taskCode() {
        return "article_discuss";
    }

    @Override
    public boolean supportsStreaming() {
        return true;
    }

    /**
     * 创建对话请求参数
     *
     * @param context AI 执行上下文
     * @return ModelRequest
     */
    @Override
    public ModelRequest createRequest(ModelTaskContext context) {
        ModelRequest.Builder builder = newRequest(
                chatModel(),
                chatMaxTokens(),
                0.2,
                loadTemplate(PromptTemplates.DISCUSSION_CHAT) + "\n\n可用工具能力：\n"
                        + prettyJson(context.getWorkspaceTools().stream()
                                .map(spec -> new Description(spec.name(), spec.description()))
                                .toList()));
        builder.addUserMessage("当前记事本数据:\n" + prettyJson(normalizeNotebook(context.getNotebookSummary())));
        if (context.getDraftReadObservation() != null) {
            builder.addUserMessage("当前稿件读取结果，仅供本轮参考：\n" + prettyJson(context.getDraftReadObservation()));
        }
        context.getWorkspaceFacts().forEach(builder::addUserMessage);
        agentMessageAssembler.toArticleMessages(context.getMessages()).forEach(builder::addMessage);
        return builder.build();
    }

    private record Description(String name, String description) {}

    /**
     * 解析对话响应
     *
     * @param rawText 原始响应文本
     * @return 解析后的助手消息
     */
    @Override
    public AgentAssistantMessage parseResponse(String rawText) {
        return aiResponseParser.parseConversation(rawText);
    }
}
