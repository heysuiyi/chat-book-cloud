package com.putl.agentservice.client;

import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.EditingChatTask;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.client.task.FirstDraftTask;
import com.putl.agentservice.client.task.DraftPolishTask;
import com.putl.agentservice.client.task.LearningChatTask;
import com.putl.agentservice.client.task.ArticleSummaryTask;
import com.putl.agentservice.client.task.NotebookSummaryTask;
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
public class DefaultModelTaskGateway implements ModelTaskGateway {

    private final ModelTaskExecutor executionEngine;
    private final DiscussionChatTask discussionChatTask;
    private final LearningChatTask learningChatTask;
    private final EditingChatTask editingChatTask;
    private final FirstDraftTask firstDraftTask;
    private final DraftPolishTask draftPolishTask;
    private final ArticleSummaryTask articleSummaryTask;
    private final NotebookSummaryTask notebookSummaryTask;

    /**
     * 构造文章 AI 任务网关
     *
     * @param executionEngine           执行引擎，负责任务的统一调度和执行
     * @param discussionChatTask        文章对话任务，处理普通讨论场景
     * @param learningChatTask          学习模式任务，处理深度学习场景
     * @param editingChatTask       编辑对话任务，处理编辑修改场景
     * @param firstDraftTask  首稿生成任务，按已确认计划生成草稿
     * @param draftPolishTask  草稿优化任务，负责对现有草稿进行优化改进
     * @param articleSummaryTask 摘要提取任务，负责从文章内容中提取关键摘要
     * @param notebookSummaryTask     笔记本摘要任务，负责对笔记本内容进行智能摘要
     */
    public DefaultModelTaskGateway(ModelTaskExecutor executionEngine,
                                     DiscussionChatTask discussionChatTask,
                                     LearningChatTask learningChatTask,
                                     EditingChatTask editingChatTask,
                                     FirstDraftTask firstDraftTask,
                                     DraftPolishTask draftPolishTask,
                                     ArticleSummaryTask articleSummaryTask,
                                     NotebookSummaryTask notebookSummaryTask) {
        this.executionEngine = executionEngine;
        this.discussionChatTask = discussionChatTask;
        this.learningChatTask = learningChatTask;
        this.editingChatTask = editingChatTask;
        this.firstDraftTask = firstDraftTask;
        this.draftPolishTask = draftPolishTask;
        this.articleSummaryTask = articleSummaryTask;
        this.notebookSummaryTask = notebookSummaryTask;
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
                articleSummaryTask,
                ModelTaskContext.builder()
                        .currentTitle(title)
                        .currentContent(content)
                        .build());
    }

    @Override
    public AiInvocationResult<AgentAssistantMessage> chat(ModelTaskContext context,
                                                          Consumer<String> chunkConsumer, StreamingControl control) {
        AgentSceneType scene = context.getSceneType() == null ? AgentSceneType.DISCUSS : context.getSceneType();
        return executionEngine.execute(resolveChatTask(scene.toRuntimeScene()), context, chunkConsumer, control);
    }

    @Override
    public AiInvocationResult<ArticleDraftResult> generateDraft(ModelTaskContext context,
                                                                Consumer<String> chunkConsumer, StreamingControl control) {
        return executionEngine.execute(firstDraftTask, context, chunkConsumer, control);
    }

    @Override
    public AiInvocationResult<ArticleDraftResult> optimizeDraft(ModelTaskContext context) {
        return executionEngine.execute(draftPolishTask, context);
    }

    @Override
    public AiInvocationResult<NotebookSummary> summarizeNotebook(ModelTaskContext context) {
        return executionEngine.execute(notebookSummaryTask, context);
    }

    /**
     * 根据场景类型解析对应的聊天任务
     *
     * @param sceneType 场景类型枚举值
     * @return 对应的文章AI任务实例
     */
    private com.putl.agentservice.client.engine.ModelTask<AgentAssistantMessage> resolveChatTask(AgentSceneType sceneType) {
        return switch (sceneType) {
            case LEARN -> learningChatTask;
            case EDIT -> editingChatTask;
            default -> discussionChatTask;
        };
    }
}
