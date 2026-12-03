package com.putl.agentservice.client;

import com.putl.agentservice.client.engine.ArticleAiContext;
import com.putl.agentservice.client.engine.ArticleAiExecutionEngine;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.ArticleEditChatTask;
import com.putl.agentservice.client.task.ArticleChatTask;
import com.putl.agentservice.client.task.ArticleDraftGenerateTask;
import com.putl.agentservice.client.task.ArticleDraftOptimizeTask;
import com.putl.agentservice.client.task.ArticleLearnTask;
import com.putl.agentservice.client.task.ArticleSummaryExtractTask;
import com.putl.agentservice.client.task.NotebookSummarizeTask;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.NotebookSummary;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/**
 * 文章 AI 任务网关。
 * <p>对外保留强类型业务接口，对内统一通过执行引擎和任务策略完成模型调用。</p>
 */
@Component
public class AnthropicArticleAiGateway implements ArticleAiGateway {

    private final ArticleAiExecutionEngine executionEngine;
    private final ArticleChatTask articleDiscussTask;
    private final ArticleLearnTask articleLearnTask;
    private final ArticleEditChatTask articleEditChatTask;
    private final ArticleDraftGenerateTask articleDraftGenerateTask;
    private final ArticleDraftOptimizeTask articleDraftOptimizeTask;
    private final ArticleSummaryExtractTask articleSummaryExtractTask;
    private final NotebookSummarizeTask notebookSummarizeTask;

    /**
     * 构造文章 AI 任务网关
     *
     * @param executionEngine           执行引擎，负责任务的统一调度和执行
     * @param articleDiscussTask        文章对话任务，处理普通讨论场景
     * @param articleLearnTask          学习模式任务，处理深度学习场景
     * @param articleEditChatTask       编辑对话任务，处理编辑修改场景
     * @param articleDraftGenerateTask  首稿生成任务，按已确认计划生成草稿
     * @param articleDraftOptimizeTask  草稿优化任务，负责对现有草稿进行优化改进
     * @param articleSummaryExtractTask 摘要提取任务，负责从文章内容中提取关键摘要
     * @param notebookSummarizeTask     笔记本摘要任务，负责对笔记本内容进行智能摘要
     */
    public AnthropicArticleAiGateway(ArticleAiExecutionEngine executionEngine,
                                     ArticleChatTask articleDiscussTask,
                                     ArticleLearnTask articleLearnTask,
                                     ArticleEditChatTask articleEditChatTask,
                                     ArticleDraftGenerateTask articleDraftGenerateTask,
                                     ArticleDraftOptimizeTask articleDraftOptimizeTask,
                                     ArticleSummaryExtractTask articleSummaryExtractTask,
                                     NotebookSummarizeTask notebookSummarizeTask) {
        this.executionEngine = executionEngine;
        this.articleDiscussTask = articleDiscussTask;
        this.articleLearnTask = articleLearnTask;
        this.articleEditChatTask = articleEditChatTask;
        this.articleDraftGenerateTask = articleDraftGenerateTask;
        this.articleDraftOptimizeTask = articleDraftOptimizeTask;
        this.articleSummaryExtractTask = articleSummaryExtractTask;
        this.notebookSummarizeTask = notebookSummarizeTask;
    }

    /**
     * 从正文中提取文章摘要
     *
     * @param title   文章标题，辅助理解文章主题
     * @param content 文章正文内容，从中提取关键信息
     * @return AI 提炼后的摘要结果，包含精炼的文章概要
     */
    @Override
    public AiInvocationResult<ArticleSummaryResponse> extractSummary(String title, String content) {
        return executionEngine.execute(
                articleSummaryExtractTask,
                ArticleAiContext.builder()
                        .currentTitle(title)
                        .currentContent(content)
                        .build());
    }

    @Override
    public AiInvocationResult<AgentAssistantMessage> chat(ArticleAiContext context,
                                                          Consumer<String> chunkConsumer, StreamingControl control) {
        AgentSceneType scene = context.getSceneType() == null ? AgentSceneType.DISCUSS : context.getSceneType();
        return executionEngine.execute(resolveChatTask(scene.toRuntimeScene()), context, chunkConsumer, control);
    }

    @Override
    public AiInvocationResult<ArticleDraftResult> generateDraft(ArticleAiContext context,
                                                                Consumer<String> chunkConsumer, StreamingControl control) {
        return executionEngine.execute(articleDraftGenerateTask, context, chunkConsumer, control);
    }

    @Override
    public AiInvocationResult<ArticleDraftResult> optimizeDraft(ArticleAiContext context) {
        return executionEngine.execute(articleDraftOptimizeTask, context);
    }

    @Override
    public AiInvocationResult<NotebookSummary> summarizeNotebook(ArticleAiContext context) {
        return executionEngine.execute(notebookSummarizeTask, context);
    }

    /**
     * 根据场景类型解析对应的聊天任务
     *
     * @param sceneType 场景类型枚举值
     * @return 对应的文章AI任务实例
     */
    private com.putl.agentservice.client.engine.ArticleAiTask<AgentAssistantMessage> resolveChatTask(AgentSceneType sceneType) {
        return switch (sceneType) {
            case LEARN -> articleLearnTask;
            case EDIT -> articleEditChatTask;
            default -> articleDiscussTask;
        };
    }
}
