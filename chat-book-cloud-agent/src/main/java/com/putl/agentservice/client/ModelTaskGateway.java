package com.putl.agentservice.client;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.NotebookSummary;

import java.util.function.Consumer;

/**
 * 文章模型任务契约。调用方提供当前业务上下文，网关选择任务模板，
 * 通过单步执行引擎返回已解析的结果。会话、草稿和记事本的持久化由调用方负责。
 */
public interface ModelTaskGateway {

    /**
     * 按 Runtime 上下文执行聊天任务。
     * @param context 包含场景、消息、记事本、可选草稿及运行指令
     * @param chunkConsumer 可选文本增量回调
     * @param control 本轮取消信号
     * @return 完整的结构化助手回复
     */
    AiInvocationResult<AgentAssistantMessage> chat(ModelTaskContext context,
                                                   Consumer<String> chunkConsumer, StreamingControl control);

    /**
     * 生成指定计划的首稿。
     * @param context 包含已确认计划及首稿运行指令
     * @param chunkConsumer 可选文本增量回调
     * @param control 本轮取消信号
     * @return 待校验和持久化的首稿内容
     * @throws IllegalArgumentException 未提供写作计划
     */
    AiInvocationResult<ArticleDraftResult> generateDraft(ModelTaskContext context,
                                                         Consumer<String> chunkConsumer, StreamingControl control);

    /**
     * 整理对话材料，生成完整的记事本候选。
     * @param context 包含消息、当前摘要、可选计划及整理指令
     * @return 更新后的候选摘要
     */
    AiInvocationResult<NotebookSummary> summarizeNotebook(ModelTaskContext context);

    default AiInvocationResult<NotebookSummary> summarizeNotebook(ModelTaskContext context, StreamingControl control) {
        return summarizeNotebook(context);
    }

    /**
     * 按当前草稿快照和 Runtime 指令进行一次润色。
     * @param context 包含当前草稿内容、用户指令和写作任务提示
     * @return 可由调用方校验并保存的候选
     */
    AiInvocationResult<ArticleDraftResult> optimizeDraft(ModelTaskContext context);

    /**
     * 从正文中提取文章摘要
     *
     * @param title   当前标题
     * @param content 当前正文内容
     * @return AI 提炼后的摘要
     */
    AiInvocationResult<ArticleSummaryResponse> extractSummary(String title, String content);

}
