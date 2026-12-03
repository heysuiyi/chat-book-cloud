package com.putl.agentservice.client.task;

import com.putl.agentservice.client.engine.request.AgentMessageAssembler;
import com.putl.agentservice.client.engine.response.AiResponseParser;
import com.putl.agentservice.client.engine.request.ArticleAiRequest;
import com.putl.agentservice.client.engine.request.ArticleAiRequestFactory;
import com.putl.agentservice.client.engine.ArticleAiContext;
import com.putl.agentservice.client.engine.request.PromptTemplateService;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.constants.PromptTemplateConstants;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import org.springframework.stereotype.Component;

@Component
public class ArticleDraftGenerateTask extends AbstractAnthropicArticleAiTask<ArticleDraftResult> {

    /**
     * 构造文章草稿生成任务
     *
     * @param properties            配置属性
     * @param requestFactory        请求工厂
     * @param promptTemplateService 提示词模板服务
     * @param agentMessageAssembler 消息转换器
     * @param aiResponseParser      AI 响应解析器
     */
    public ArticleDraftGenerateTask(AgentModelProperties properties,
                                    ArticleAiRequestFactory requestFactory,
                                    PromptTemplateService promptTemplateService,
                                    AgentMessageAssembler agentMessageAssembler,
                                    AiResponseParser aiResponseParser) {
        super(properties, requestFactory, promptTemplateService, agentMessageAssembler, aiResponseParser);
    }

    /**
     * 获取任务编码
     *
     * @return 任务编码
     */
    @Override
    public String taskCode() {
        return "article_generate";
    }

    /**
     * 当前任务支持流式响应
     *
     * @return true
     */
    @Override
    public boolean supportsStreaming() {
        return true;
    }

    /**
     * 创建草稿生成请求参数
     *
     * @param context AI 执行上下文
     * @return ArticleAiRequest
     */
    @Override
    public ArticleAiRequest createRequest(ArticleAiContext context) {
        return newRequest(
                generateModel(),
                generateMaxTokens(),
                0.2,
                loadTemplate(PromptTemplateConstants.ARTICLE_GENERATE))
                .addUserMessage(buildGeneratePrompt(context))
                .build();
    }

    /**
     * 解析草稿生成响应
     *
     * @param rawText 原始响应文本
     * @return 解析后的草稿结果
     */
    @Override
    public ArticleDraftResult parseResponse(String rawText) {
        return aiResponseParser.parseJsonObject(rawText, ArticleDraftResult.class);
    }

    /**
     * 构建草稿生成提示词
     *
     * @param context AI 执行上下文
     * @return 包含已确认计划的用户消息
     * @throws IllegalArgumentException 未提供写作计划
     */
    private String buildGeneratePrompt(ArticleAiContext context) {
        if (context.getWritingPlan() == null) {
            throw new IllegalArgumentException("生成首稿需要已确认的写作计划");
        }
        return "已确认的写作计划 JSON:\n" + prettyJson(context.getWritingPlan());
    }
}
