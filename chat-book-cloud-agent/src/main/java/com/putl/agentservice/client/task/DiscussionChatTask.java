package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.ModelResponseParser;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.request.ModelRequestFactory;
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
                           com.putl.agentservice.client.engine.request.PromptTemplateService promptTemplateService,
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
        if (context.isDirectReply()) {
            var builder = newRequest(chatModel(), chatMaxTokens(), 0.2, """
                    直接回应用户当前消息。问候或闲聊用自然的对话语气；表达挫折时先回应感受。
                    只有用户在这一轮明确问意见时，才针对问题给意见。无需布置后续工作或输出代码。
                    草稿仅供当前咨询参考，既有对话中的工作请求也不会自动延续到本轮。
                    只输出一个 JSON 对象：{"messageType":"text","content":"回复","payload":null}。
                    """);
            if (context.getCurrentContent() != null) {
                builder.addUserMessage("供咨询参考的草稿数据：\n" + context.getCurrentContent());
            }
            agentMessageAssembler.toArticleMessages(context.getMessages()).forEach(builder::addMessage);
            return builder.build();
        }

        ModelRequest.Builder builder = newRequest(
                chatModel(),
                chatMaxTokens(),
                0.2,
                loadTemplate(PromptTemplates.DISCUSSION_CHAT));
        builder.addUserMessage("当前记事本数据:\n" + prettyJson(normalizeNotebook(context.getNotebookSummary())));
        if (context.getWritingPlan() != null) {
            builder.addUserMessage("当前写作计划数据:\n" + prettyJson(context.getWritingPlan()));
        }
        agentMessageAssembler.toArticleMessages(context.getMessages()).forEach(builder::addMessage);
        return builder.build();
    }

    /**
     * 解析对话响应
     *
     * @param rawText 原始响应文本
     * @return 解析后的助手消息
     */
    @Override
    public AgentAssistantMessage parseResponse(String rawText) {
        return aiResponseParser.parseStructuredChat(rawText);
    }
}
